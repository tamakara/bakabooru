package com.tamakara.bakabooru.module.analysis.service;

import com.tamakara.bakabooru.config.AnalysisProperties;
import com.tamakara.bakabooru.module.analysis.entity.AnalysisJob;
import com.tamakara.bakabooru.module.analysis.entity.AnalysisJobStatus;
import com.tamakara.bakabooru.module.analysis.repository.AnalysisJobRepository;
import com.tamakara.bakabooru.module.image.entity.Image;
import com.tamakara.bakabooru.module.image.entity.ImageEmbedding;
import com.tamakara.bakabooru.module.image.entity.ImageTagRelation;
import com.tamakara.bakabooru.module.image.entity.Tag;
import com.tamakara.bakabooru.module.image.repository.ImageRepository;
import com.tamakara.bakabooru.module.image.service.TagService;
import com.tamakara.bakabooru.module.model.client.InferenceClient;
import com.tamakara.bakabooru.module.model.service.ModelService;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import com.tamakara.bakabooru.module.storage.service.MediaService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * Simple 2-thread bounded producer-consumer pipeline:
 *   [Prefetcher] claims one batch & reads bytes sequentially -> ArrayBlockingQueue(2) -> [Consumer] batch GPU inference & DB write.
 * Naturally pipelines disk I/O with GPU compute while back-pressuring disk reads when GPU is busy.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnalysisJobWorker {

    private static final int QUEUE_CAPACITY = 2;

    private final AnalysisJobRepository jobRepository;
    private final ImageRepository imageRepository;
    private final InferenceClient inferenceClient;
    private final ModelService modelService;
    private final TagService tagService;
    private final SettingService settingService;
    private final MediaService mediaService;
    private final AnalysisProperties properties;
    private final TransactionTemplate transactionTemplate;

    private final String workerId = UUID.randomUUID().toString();
    private final BlockingQueue<PrefetchedBatch> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);

    private volatile boolean running = true;
    private Thread prefetcherThread;
    private Thread consumerThread;

    @PostConstruct
    void startPipeline() {
        int batchSize = effectiveBatchSize();
        prefetcherThread = new Thread(this::prefetchLoop, "analysis-prefetcher");
        prefetcherThread.setDaemon(true);
        consumerThread = new Thread(this::consumeLoop, "analysis-consumer");
        consumerThread.setDaemon(true);
        prefetcherThread.start();
        consumerThread.start();
        log.info("AnalysisJobWorker pipeline started (batchSize={}, queueCapacity={})", batchSize, QUEUE_CAPACITY);
    }

    @PreDestroy
    void stopPipeline() {
        running = false;
        if (prefetcherThread != null) {
            prefetcherThread.interrupt();
        }
        if (consumerThread != null) {
            consumerThread.interrupt();
        }
    }

    @Scheduled(fixedRateString = "${app.analysis.heartbeat-interval-ms:30000}")
    public void extendActiveLocks() {
        Instant now = Instant.now();
        transactionTemplate.executeWithoutResult(status -> jobRepository.extendWorkerLocks(
                workerId,
                AnalysisJobStatus.RUNNING,
                now.plus(properties.getLockDuration()),
                now
        ));
    }

    private void prefetchLoop() {
        sleepQuietly(properties.getInitialDelayMs());
        while (running) {
            try {
                List<JobInput> claimed = claimNextBatch();
                if (claimed == null || claimed.isEmpty()) {
                    sleepQuietly(properties.getPollIntervalMs());
                    continue;
                }

                List<ReadyItem> ready = new ArrayList<>(claimed.size());
                for (JobInput input : claimed) {
                    if (!running) {
                        return;
                    }
                    try {
                        byte[] bytes = mediaService.readOriginalBytes(input.hash());
                        ready.add(new ReadyItem(input, bytes));
                    } catch (NoSuchElementException ex) {
                        failPermanently(input.jobId(), "原图对象不存在");
                    } catch (Exception ex) {
                        markRetryOrFailure(input.jobId(), ex);
                    }
                }

                if (!ready.isEmpty()) {
                    String capability = ready.get(0).input().capability();
                    String modelId = ready.get(0).input().modelId();
                    // Blocks automatically when 2 batches are already prefetched (back-pressure).
                    queue.put(new PrefetchedBatch(capability, modelId, ready));
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                log.warn("Analysis prefetcher error: {}", ex.getMessage());
                sleepQuietly(properties.getPollIntervalMs());
            }
        }
    }

    private void consumeLoop() {
        while (running) {
            try {
                PrefetchedBatch batch = queue.take();
                processBatch(batch);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                log.warn("Analysis consumer error: {}", ex.getMessage());
            }
        }
    }

    private List<JobInput> claimNextBatch() {
        int batchSize = effectiveBatchSize();
        return transactionTemplate.execute(status -> {
            Set<String> pausedModels = settingService.getPausedModels();
            Instant now = Instant.now();
            List<AnalysisJob> jobs = pausedModels.isEmpty()
                    ? jobRepository.findNextClaimableBatch(now, batchSize)
                    : jobRepository.findNextClaimableBatchExcluding(now, pausedModels, batchSize);
            if (jobs.isEmpty()) {
                return List.of();
            }

            List<JobInput> inputs = new ArrayList<>(jobs.size());
            List<Image> dirtyImages = new ArrayList<>(jobs.size());
            for (AnalysisJob job : jobs) {
                job.setStatus(AnalysisJobStatus.RUNNING);
                job.setAttempts(job.getAttempts() + 1);
                job.setLockedBy(workerId);
                job.setLockedUntil(now.plus(properties.getLockDuration()));
                job.setUpdatedAt(now);

                Image image = job.getImage();
                image.setStatus("ANALYZING");
                image.setAnalysisError(null);
                if ("VECTORS".equals(job.getCapability())) {
                    image.getEmbeddings().stream()
                            .filter(e -> job.getModelId().equals(e.getModelId()))
                            .forEach(e -> e.setStatus("PROCESSING"));
                }
                dirtyImages.add(image);
                inputs.add(new JobInput(
                        job.getId(),
                        image.getHash(),
                        image.getFileName(),
                        job.getCapability(),
                        job.getModelId()
                ));
            }
            jobRepository.saveAllAndFlush(jobs);
            imageRepository.saveAll(dirtyImages);
            return inputs;
        });
    }

    private void processBatch(PrefetchedBatch batch) {
        List<ReadyItem> ready = batch.items();
        List<InferenceClient.ImagePayload> payloads = ready.stream()
                .map(it -> new InferenceClient.ImagePayload(it.bytes(), it.input().fileName()))
                .toList();

        try {
            if ("TAGS".equals(batch.capability())) {
                double threshold = modelService.defaultThresholdOf(batch.modelId());
                var resp = inferenceClient.analyzeTagsBatch(payloads, batch.modelId(), threshold);
                if (resp == null || resp.items() == null || resp.items().size() != ready.size()) {
                    throw new IllegalStateException("推理服务未返回有效的批量标签结果");
                }
                transactionTemplate.executeWithoutResult(tx -> {
                    for (int i = 0; i < ready.size(); i++) {
                        Long jid = ready.get(i).input().jobId();
                        var item = resp.items().get(i);
                        if (item.error() != null && !item.error().isBlank()) {
                            failPermanentlyInTx(jid, item.error());
                        } else if (item.tags() == null) {
                            markRetryOrFailureInTx(jid, "推理服务未返回有效标签结果");
                        } else {
                            completeTagsJob(jid, item.tags());
                        }
                    }
                });
            } else {
                var resp = inferenceClient.analyzeVectorsBatch(payloads, batch.modelId());
                if (resp == null || resp.items() == null || resp.items().size() != ready.size()) {
                    throw new IllegalStateException("推理服务未返回有效的批量向量结果");
                }
                transactionTemplate.executeWithoutResult(tx -> {
                    for (int i = 0; i < ready.size(); i++) {
                        Long jid = ready.get(i).input().jobId();
                        var item = resp.items().get(i);
                        if (item.error() != null && !item.error().isBlank()) {
                            failPermanentlyInTx(jid, item.error());
                        } else if (item.embedding() == null || item.embedding().isEmpty()) {
                            markRetryOrFailureInTx(jid, "推理服务未返回有效向量结果");
                        } else {
                            double[] vec = item.embedding().stream().mapToDouble(Double::doubleValue).toArray();
                            completeVectorJob(jid, vec);
                        }
                    }
                });
            }
        } catch (Exception ex) {
            String message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            log.warn("Analysis batch ({}, size={}) failed: {}", batch.modelId(), ready.size(), message);
            transactionTemplate.executeWithoutResult(tx -> {
                for (ReadyItem item : ready) {
                    markRetryOrFailureInTx(item.input().jobId(), message);
                }
            });
        }
    }

    private void completeTagsJob(Long jobId, List<InferenceClient.PredictedTag> predictedTags) {
        AnalysisJob job = jobRepository.findById(jobId).orElse(null);
        if (!owns(job)) {
            return;
        }
        Image image = job.getImage();

        Map<Long, ImageTagRelation> existingAiByTagId = new HashMap<>();
        Set<Long> allTagIds = new HashSet<>();
        for (ImageTagRelation rel : image.getTagRelations()) {
            if (rel.getTag() != null && rel.getTag().getId() != null) {
                allTagIds.add(rel.getTag().getId());
                if ("AI".equals(rel.getSourceType())) {
                    existingAiByTagId.put(rel.getTag().getId(), rel);
                }
            }
        }

        for (InferenceClient.PredictedTag predicted : predictedTags) {
            Tag tag = tagService.findOrCreateTag(predicted.name(), predicted.category());
            if (tag == null) {
                continue;
            }
            ImageTagRelation existingAi = existingAiByTagId.remove(tag.getId());
            if (existingAi != null) {
                existingAi.setScore(predicted.score());
            } else if (allTagIds.add(tag.getId())) {
                image.getTagRelations().add(new ImageTagRelation(image, tag, predicted.score(), "AI"));
            }
        }

        if (!existingAiByTagId.isEmpty()) {
            Set<ImageTagRelation> stale = new HashSet<>(existingAiByTagId.values());
            image.getTagRelations().removeIf(stale::contains);
        }

        finishJob(job, image);
    }

    private void completeVectorJob(Long jobId, double[] vector) {
        AnalysisJob job = jobRepository.findById(jobId).orElse(null);
        if (!owns(job)) {
            return;
        }
        Image image = job.getImage();
        String modelId = job.getModelId();
        Instant now = Instant.now();

        ImageEmbedding emb = image.getEmbeddings().stream()
                .filter(e -> modelId.equals(e.getModelId()))
                .findFirst()
                .orElseGet(() -> {
                    ImageEmbedding created = new ImageEmbedding();
                    created.setImage(image);
                    created.setModelId(modelId);
                    image.getEmbeddings().add(created);
                    return created;
                });
        emb.setEmbedding(vector);
        emb.setStatus("READY");
        emb.setErrorMessage(null);
        emb.setComputedAt(now);

        finishJob(job, image);
    }

    private void finishJob(AnalysisJob job, Image image) {
        Instant now = Instant.now();
        job.setStatus(AnalysisJobStatus.COMPLETED);
        job.setErrorMessage(null);
        job.setLockedBy(null);
        job.setLockedUntil(null);
        job.setUpdatedAt(now);
        job.setCompletedAt(now);
        jobRepository.save(job);
        refreshImageStatus(image);
    }

    private void failPermanently(Long jobId, String reason) {
        transactionTemplate.executeWithoutResult(status -> failPermanentlyInTx(jobId, reason));
    }

    private void failPermanentlyInTx(Long jobId, String reason) {
        AnalysisJob job = jobRepository.findById(jobId).orElse(null);
        if (!owns(job)) {
            return;
        }
        Instant now = Instant.now();
        job.setStatus(AnalysisJobStatus.FAILED);
        job.setErrorMessage(reason);
        job.setLockedBy(null);
        job.setLockedUntil(null);
        job.setUpdatedAt(now);
        job.setCompletedAt(now);
        jobRepository.save(job);
        Image image = job.getImage();
        image.setStatus("ERROR");
        image.setAnalysisError(reason);
        imageRepository.save(image);
    }

    private void markRetryOrFailure(Long jobId, Exception error) {
        String message = error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName();
        log.warn("Analysis job {} failed: {}", jobId, message);
        transactionTemplate.executeWithoutResult(status -> markRetryOrFailureInTx(jobId, message));
    }

    private void markRetryOrFailureInTx(Long jobId, String message) {
        AnalysisJob job = jobRepository.findById(jobId).orElse(null);
        if (!owns(job)) {
            return;
        }
        Instant now = Instant.now();
        job.setErrorMessage(message);
        job.setLockedBy(null);
        job.setLockedUntil(null);
        job.setUpdatedAt(now);

        if (job.getAttempts() >= properties.getMaxAttempts()) {
            job.setStatus(AnalysisJobStatus.FAILED);
            job.setCompletedAt(now);
        } else {
            job.setStatus(AnalysisJobStatus.PENDING);
            job.setNextRetryAt(now.plus(retryDelay(job.getAttempts())));
        }
        jobRepository.save(job);

        Image image = job.getImage();
        image.setAnalysisError(message);
        if (job.getStatus() == AnalysisJobStatus.FAILED && "VECTORS".equals(job.getCapability())) {
            image.getEmbeddings().stream()
                    .filter(e -> job.getModelId().equals(e.getModelId()))
                    .forEach(e -> {
                        e.setStatus("FAILED");
                        e.setErrorMessage(message);
                    });
        }
        refreshImageStatus(image);
    }

    private void refreshImageStatus(Image image) {
        if (jobRepository.existsByImageIdAndStatusIn(image.getId(),
                List.of(AnalysisJobStatus.PENDING, AnalysisJobStatus.RUNNING))) {
            image.setStatus("ANALYZING");
        } else {
            AnalysisJob latest = jobRepository.findFirstByImageIdOrderByUpdatedAtDesc(image.getId()).orElse(null);
            if (latest != null && latest.getStatus() == AnalysisJobStatus.FAILED) {
                image.setStatus("ERROR");
                image.setAnalysisError(latest.getErrorMessage());
            } else {
                image.setStatus("NORMAL");
                image.setAnalysisError(null);
            }
        }
        imageRepository.save(image);
    }

    private boolean owns(AnalysisJob job) {
        return job != null && job.getStatus() == AnalysisJobStatus.RUNNING && workerId.equals(job.getLockedBy());
    }

    private int effectiveBatchSize() {
        return Math.max(1, Math.min(properties.getBatchSize(), 64));
    }

    private Duration retryDelay(int attempts) {
        long mult = 1L << Math.min(Math.max(attempts - 1, 0), 10);
        long delay = Math.min(properties.getRetryBaseDelaySeconds() * mult, properties.getRetryMaxDelaySeconds());
        return Duration.ofSeconds(delay);
    }

    private void sleepQuietly(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private record JobInput(Long jobId, String hash, String fileName, String capability, String modelId) {
    }

    private record ReadyItem(JobInput input, byte[] bytes) {
    }

    private record PrefetchedBatch(String capability, String modelId, List<ReadyItem> items) {
    }
}
