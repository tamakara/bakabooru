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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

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

    @PostConstruct
    void initPool() {
        int threads = Math.max(1, properties.getWorkerThreads());
        this.executor = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "analysis-worker-" + workerId.substring(0, 6));
            t.setDaemon(true);
            return t;
        });
        this.slots = new Semaphore(threads);
        log.info("AnalysisJobWorker started with {} concurrent worker threads", threads);
    }

    @PreDestroy
    void shutdownPool() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Scheduled(
            fixedDelayString = "${app.analysis.poll-interval-ms:1000}",
            initialDelayString = "${app.analysis.initial-delay-ms:2000}"
    )
    public void dispatchAvailableJobs() {
        while (slots.tryAcquire()) {
            Long jobId;
            try {
                jobId = claimNextJob();
            } catch (Exception ex) {
                slots.release();
                log.warn("Failed to claim analysis job: {}", ex.getMessage());
                return;
            }
            if (jobId == null) {
                slots.release();
                return;
            }
            final Long claimedId = jobId;
            executor.submit(() -> {
                try {
                    executeJob(claimedId);
                } finally {
                    slots.release();
                }
            });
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

    private Long claimNextJob() {
        return transactionTemplate.execute(status -> jobRepository.findNextClaimable(Instant.now()).map(job -> {
            Instant now = Instant.now();
            job.setStatus(AnalysisJobStatus.RUNNING);
            job.setAttempts(job.getAttempts() + 1);
            job.setLockedBy(workerId);
            job.setLockedUntil(now.plus(properties.getLockDuration()));
            job.setUpdatedAt(now);
            jobRepository.saveAndFlush(job);

            Image image = job.getImage();
            image.setStatus("ANALYZING");
            image.setAnalysisError(null);
            if ("VECTORS".equals(job.getCapability())) {
                image.getEmbeddings().stream()
                        .filter(e -> job.getModelId().equals(e.getModelId()))
                        .forEach(e -> e.setStatus("PROCESSING"));
            }
            imageRepository.save(image);
            return job.getId();
        }).orElse(null));
    }

    private void executeJob(Long jobId) {
        try {
            JobInput input = transactionTemplate.execute(status -> jobRepository.findById(jobId)
                    .map(job -> new JobInput(job.getImage().getHash(), job.getImage().getFileName(), job.getCapability(), job.getModelId()))
                    .orElse(null));
            if (input == null) {
                return;
            }
            if (!mediaService.originalExists(input.hash())) {
                failPermanently(jobId, "原图对象不存在");
                return;
            }

            byte[] imageBytes = mediaService.readOriginalBytes(input.hash());
            if ("TAGS".equals(input.capability())) {
                double threshold = settingService.getModelThreshold(
                        input.modelId(),
                        modelService.defaultThresholdOf(input.modelId())
                );
                var resp = inferenceClient.analyzeTags(imageBytes, input.fileName(), input.modelId(), threshold);
                if (resp == null || resp.tags() == null) {
                    throw new IllegalStateException("推理服务未返回有效标签结果");
                }
                transactionTemplate.executeWithoutResult(tx -> completeTagsJob(jobId, resp.tags()));
            } else {
                var resp = inferenceClient.analyzeVectors(imageBytes, input.fileName(), input.modelId());
                if (resp == null || resp.embedding() == null || resp.embedding().isEmpty()) {
                    throw new IllegalStateException("推理服务未返回有效向量结果");
                }
                double[] vec = resp.embedding().stream().mapToDouble(Double::doubleValue).toArray();
                transactionTemplate.executeWithoutResult(tx -> completeVectorJob(jobId, vec));
            }
        } catch (Exception ex) {
            markRetryOrFailure(jobId, ex);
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
        transactionTemplate.executeWithoutResult(status -> {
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
        });
    }

    private void markRetryOrFailure(Long jobId, Exception error) {
        String message = error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName();
        log.warn("Analysis job {} failed: {}", jobId, message);
        transactionTemplate.executeWithoutResult(status -> {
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
        });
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

    private record JobInput(String hash, String fileName, String capability, String modelId) {
    }
}
