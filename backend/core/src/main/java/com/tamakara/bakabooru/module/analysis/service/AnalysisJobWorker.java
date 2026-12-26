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
import java.util.concurrent.*;

@Slf4j
@Component
@RequiredArgsConstructor
public class AnalysisJobWorker {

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
    private ExecutorService executor;
    private Semaphore slots;
    private volatile boolean shuttingDown = false;

    @PostConstruct
    void initPool() {
        int threads = Math.max(1, properties.getWorkerThreads());
        int batchSize = Math.max(1, Math.min(properties.getBatchSize(), 64));
        this.executor = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "analysis-worker-" + workerId.substring(0, 6));
            t.setDaemon(true);
            return t;
        });
        this.slots = new Semaphore(threads);
        log.info("AnalysisJobWorker started with {} worker threads, batchSize={}", threads, batchSize);
    }

    @PreDestroy
    void shutdownPool() {
        shuttingDown = true;
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Scheduled(
            fixedDelayString = "${app.analysis.poll-interval-ms:1000}",
            initialDelayString = "${app.analysis.initial-delay-ms:2000}"
    )
    public void dispatchAvailableJobs() {
        if (shuttingDown) {
            return;
        }
        while (!shuttingDown && slots.tryAcquire()) {
            List<Long> jobIds;
            try {
                jobIds = claimNextBatch();
            } catch (Exception ex) {
                slots.release();
                log.warn("Failed to claim analysis job batch: {}", ex.getMessage());
                return;
            }
            if (jobIds == null || jobIds.isEmpty()) {
                slots.release();
                return;
            }
            final List<Long> claimedIds = jobIds;
            try {
                executor.submit(() -> {
                    try {
                        executeBatch(claimedIds);
                    } finally {
                        slots.release();
                        if (!shuttingDown) {
                            // Immediately pipeline next batch without waiting for the 1s poll timer.
                            dispatchAvailableJobs();
                        }
                    }
                });
            } catch (RejectedExecutionException ex) {
                slots.release();
                return;
            }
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

    private List<Long> claimNextBatch() {
        int batchSize = Math.max(1, Math.min(properties.getBatchSize(), 64));
        return transactionTemplate.execute(status -> {
            Set<String> pausedModels = settingService.getPausedModels();
            Instant now = Instant.now();
            List<AnalysisJob> jobs = pausedModels.isEmpty()
                    ? jobRepository.findNextClaimableBatch(now, batchSize)
                    : jobRepository.findNextClaimableBatchExcluding(now, pausedModels, batchSize);
            if (jobs.isEmpty()) {
                return List.of();
            }
            List<Long> ids = new ArrayList<>(jobs.size());
            List<Image> dirtyImages = new ArrayList<>(jobs.size());
            for (AnalysisJob job : jobs) {
                job.setStatus(AnalysisJobStatus.RUNNING);
                job.setAttempts(job.getAttempts() + 1);
                job.setLockedBy(workerId);
                job.setLockedUntil(now.plus(properties.getLockDuration()));
                job.setUpdatedAt(now);
                ids.add(job.getId());

                Image image = job.getImage();
                image.setStatus("ANALYZING");
                image.setAnalysisError(null);
                if ("VECTORS".equals(job.getCapability())) {
                    image.getEmbeddings().stream()
                            .filter(e -> job.getModelId().equals(e.getModelId()))
                            .forEach(e -> e.setStatus("PROCESSING"));
                }
                dirtyImages.add(image);
            }
            jobRepository.saveAllAndFlush(jobs);
            imageRepository.saveAll(dirtyImages);
            return ids;
        });
    }

    private void executeBatch(List<Long> jobIds) {
        List<JobInput> inputs = transactionTemplate.execute(status -> {
            List<AnalysisJob> found = jobRepository.findAllById(jobIds);
            Map<Long, AnalysisJob> byId = new HashMap<>(found.size());
            for (AnalysisJob j : found) {
                byId.put(j.getId(), j);
            }
            List<JobInput> ordered = new ArrayList<>(jobIds.size());
            for (Long id : jobIds) {
                AnalysisJob job = byId.get(id);
                if (owns(job)) {
                    ordered.add(new JobInput(
                            job.getId(),
                            job.getImage().getHash(),
                            job.getImage().getFileName(),
                            job.getCapability(),
                            job.getModelId()
                    ));
                }
            }
            return ordered;
        });
        if (inputs == null || inputs.isEmpty()) {
            return;
        }

        // Concurrently read image bytes from S3/MinIO using virtual threads.
        List<LoadedImage> loaded = loadImagesConcurrently(inputs);
        List<LoadedImage> ready = new ArrayList<>(loaded.size());
        for (LoadedImage item : loaded) {
            if (item.missing()) {
                failPermanently(item.input().jobId(), "原图对象不存在");
            } else if (item.readError() != null) {
                markRetryOrFailure(item.input().jobId(), item.readError());
            } else {
                ready.add(item);
            }
        }
        if (ready.isEmpty()) {
            return;
        }

        String capability = ready.get(0).input().capability();
        String modelId = ready.get(0).input().modelId();
        List<InferenceClient.ImagePayload> payloads = ready.stream()
                .map(it -> new InferenceClient.ImagePayload(it.bytes(), it.input().fileName()))
                .toList();

        try {
            if ("TAGS".equals(capability)) {
                double threshold = modelService.defaultThresholdOf(modelId);
                var resp = inferenceClient.analyzeTagsBatch(payloads, modelId, threshold);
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
                var resp = inferenceClient.analyzeVectorsBatch(payloads, modelId);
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
            log.warn("Analysis batch ({}, size={}) failed: {}", modelId, ready.size(), message);
            transactionTemplate.executeWithoutResult(tx -> {
                for (LoadedImage item : ready) {
                    markRetryOrFailureInTx(item.input().jobId(), message);
                }
            });
        }
    }

    private List<LoadedImage> loadImagesConcurrently(List<JobInput> inputs) {
        if (inputs.size() == 1) {
            return List.of(readSingleImage(inputs.get(0)));
        }
        try (ExecutorService ioPool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<LoadedImage>> futures = new ArrayList<>(inputs.size());
            for (JobInput input : inputs) {
                futures.add(ioPool.submit(() -> readSingleImage(input)));
            }
            List<LoadedImage> results = new ArrayList<>(inputs.size());
            for (int i = 0; i < futures.size(); i++) {
                try {
                    results.add(futures.get(i).get());
                } catch (Exception ex) {
                    results.add(new LoadedImage(inputs.get(i), null, false, ex));
                }
            }
            return results;
        }
    }

    private LoadedImage readSingleImage(JobInput input) {
        try {
            if (!mediaService.originalExists(input.hash())) {
                return new LoadedImage(input, null, true, null);
            }
            byte[] bytes = mediaService.readOriginalBytes(input.hash());
            return new LoadedImage(input, bytes, false, null);
        } catch (Exception ex) {
            return new LoadedImage(input, null, false, ex);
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

    private Duration retryDelay(int attempts) {
        long mult = 1L << Math.min(Math.max(attempts - 1, 0), 10);
        long delay = Math.min(properties.getRetryBaseDelaySeconds() * mult, properties.getRetryMaxDelaySeconds());
        return Duration.ofSeconds(delay);
    }

    private record JobInput(Long jobId, String hash, String fileName, String capability, String modelId) {
    }

    private record LoadedImage(JobInput input, byte[] bytes, boolean missing, Exception readError) {
    }
}
