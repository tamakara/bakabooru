package com.tamakara.bakabooru.module.analysis.service;

import com.tamakara.bakabooru.module.analysis.dto.AnalysisQueueSummaryDto;
import com.tamakara.bakabooru.module.analysis.dto.ModelJobsResponseDto;
import com.tamakara.bakabooru.module.analysis.entity.AnalysisJob;
import com.tamakara.bakabooru.module.analysis.entity.AnalysisJobStatus;
import com.tamakara.bakabooru.module.analysis.repository.AnalysisJobRepository;
import com.tamakara.bakabooru.module.image.entity.Image;
import com.tamakara.bakabooru.module.image.entity.ImageEmbedding;
import com.tamakara.bakabooru.module.image.repository.ImageRepository;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import com.tamakara.bakabooru.module.storage.service.MediaService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;

@Service
@RequiredArgsConstructor
public class AnalysisJobService {

    private static final List<AnalysisJobStatus> ACTIVE_STATUSES =
            List.of(AnalysisJobStatus.PENDING, AnalysisJobStatus.RUNNING);

    private final AnalysisJobRepository jobRepository;
    private final ImageRepository imageRepository;
    private final SettingService settingService;
    private final MediaService mediaService;
    private final NamedParameterJdbcTemplate jdbcTemplate;

    @Transactional
    public void enqueueActiveModels(Image image) {
        String taggerId = settingService.getActiveTaggerId();
        if (StringUtils.hasText(taggerId)) {
            enqueueCapability(image, "TAGS", taggerId);
        }
        String embeddingId = settingService.getActiveEmbeddingId();
        if (StringUtils.hasText(embeddingId)) {
            enqueueCapability(image, "VECTORS", embeddingId);
        }
    }

    @Transactional
    public void enqueueTags(Long imageId) {
        String taggerId = settingService.getActiveTaggerId();
        if (!StringUtils.hasText(taggerId)) {
            throw new IllegalStateException("请先在设置页启用一个标签模型");
        }
        Image image = imageRepository.findById(imageId)
                .orElseThrow(() -> new NoSuchElementException("图片不存在: " + imageId));
        enqueueCapability(image, "TAGS", taggerId);
    }

    @Transactional
    public void enqueueVectors(Long imageId) {
        String embeddingId = settingService.getActiveEmbeddingId();
        if (!StringUtils.hasText(embeddingId)) {
            throw new IllegalStateException("请先在设置页启用一个语义检索模型");
        }
        Image image = imageRepository.findById(imageId)
                .orElseThrow(() -> new NoSuchElementException("图片不存在: " + imageId));
        enqueueCapability(image, "VECTORS", embeddingId);
    }

    @Transactional
    public int enqueueBatchTags(List<Long> imageIds) {
        String taggerId = settingService.getActiveTaggerId();
        if (!StringUtils.hasText(taggerId)) {
            throw new IllegalStateException("请先在设置页启用一个标签模型");
        }
        int count = 0;
        for (Image image : imageRepository.findAllById(imageIds)) {
            enqueueCapability(image, "TAGS", taggerId);
            count++;
        }
        return count;
    }

    @Transactional
    public int enqueueBatchVectors(List<Long> imageIds) {
        String embeddingId = settingService.getActiveEmbeddingId();
        if (!StringUtils.hasText(embeddingId)) {
            throw new IllegalStateException("请先在设置页启用一个语义检索模型");
        }
        int count = 0;
        for (Image image : imageRepository.findAllById(imageIds)) {
            enqueueCapability(image, "VECTORS", embeddingId);
            count++;
        }
        return count;
    }

    /** Enqueues vector generation for all images missing an embedding for the given (or active) model (bulk SQL). */
    @Transactional
    public int backfillMissingVectors(String requestedModelId) {
        String modelId = StringUtils.hasText(requestedModelId)
                ? requestedModelId.trim()
                : settingService.getActiveEmbeddingId();
        if (!StringUtils.hasText(modelId)) {
            throw new IllegalStateException("请先启用一个语义检索模型");
        }
        Timestamp now = Timestamp.from(Instant.now());
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("modelId", modelId)
                .addValue("now", now);

        jdbcTemplate.update("""
                INSERT INTO image_embeddings (image_id, model_id, status, error_message)
                SELECT i.id, :modelId, 'PENDING', NULL
                FROM images i
                WHERE NOT EXISTS (
                    SELECT 1 FROM image_embeddings e
                    WHERE e.image_id = i.id AND e.model_id = :modelId AND e.status = 'READY'
                )
                ON CONFLICT (image_id, model_id) DO UPDATE
                SET status = 'PENDING', error_message = NULL
                WHERE image_embeddings.status <> 'READY'
                """, params);

        int inserted = jdbcTemplate.update("""
                INSERT INTO analysis_jobs (image_id, capability, model_id, status, attempts, next_retry_at, created_at, updated_at)
                SELECT i.id, 'VECTORS', :modelId, 'PENDING', 0, :now, :now, :now
                FROM images i
                WHERE NOT EXISTS (
                    SELECT 1 FROM image_embeddings e
                    WHERE e.image_id = i.id AND e.model_id = :modelId AND e.status = 'READY'
                )
                ON CONFLICT DO NOTHING
                """, params);

        jdbcTemplate.update("""
                UPDATE images i
                SET status = 'ANALYZING', analysis_error = NULL
                WHERE i.status <> 'ANALYZING'
                  AND EXISTS (
                      SELECT 1 FROM analysis_jobs j
                      WHERE j.image_id = i.id
                        AND j.capability = 'VECTORS'
                        AND j.model_id = :modelId
                        AND j.status IN ('PENDING', 'RUNNING')
                  )
                """, params);

        return inserted;
    }

    /** Enqueues AI tagging for all images that have no AI-generated tags yet (bulk SQL). */
    @Transactional
    public int backfillMissingTags(String requestedModelId) {
        String modelId = StringUtils.hasText(requestedModelId)
                ? requestedModelId.trim()
                : settingService.getActiveTaggerId();
        if (!StringUtils.hasText(modelId)) {
            throw new IllegalStateException("请先启用一个标签模型");
        }
        Timestamp now = Timestamp.from(Instant.now());
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("modelId", modelId)
                .addValue("now", now);

        int inserted = jdbcTemplate.update("""
                INSERT INTO analysis_jobs (image_id, capability, model_id, status, attempts, next_retry_at, created_at, updated_at)
                SELECT i.id, 'TAGS', :modelId, 'PENDING', 0, :now, :now, :now
                FROM images i
                WHERE NOT EXISTS (
                    SELECT 1 FROM image_tag_relation r
                    WHERE r.image_id = i.id AND r.source_type = 'AI'
                )
                ON CONFLICT DO NOTHING
                """, params);

        jdbcTemplate.update("""
                UPDATE images i
                SET status = 'ANALYZING', analysis_error = NULL
                WHERE i.status <> 'ANALYZING'
                  AND EXISTS (
                      SELECT 1 FROM analysis_jobs j
                      WHERE j.image_id = i.id
                        AND j.capability = 'TAGS'
                        AND j.model_id = :modelId
                        AND j.status IN ('PENDING', 'RUNNING')
                  )
                """, params);

        return inserted;
    }

    @Transactional
    public int retryAllFailed(String modelId) {
        String safeModel = StringUtils.hasText(modelId) ? modelId.trim() : null;
        Timestamp now = Timestamp.from(Instant.now());
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("modelId", safeModel, java.sql.Types.VARCHAR)
                .addValue("now", now);

        int retried = jdbcTemplate.update("""
                UPDATE analysis_jobs j
                SET status = 'PENDING',
                    attempts = 0,
                    next_retry_at = :now,
                    locked_by = NULL,
                    locked_until = NULL,
                    error_message = NULL,
                    completed_at = NULL,
                    updated_at = :now
                WHERE j.status = 'FAILED'
                  AND (CAST(:modelId AS VARCHAR) IS NULL OR j.model_id = CAST(:modelId AS VARCHAR))
                  AND NOT EXISTS (
                      SELECT 1 FROM analysis_jobs a
                      WHERE a.image_id = j.image_id
                        AND a.capability = j.capability
                        AND a.model_id = j.model_id
                        AND a.status IN ('PENDING', 'RUNNING')
                  )
                """, params);

        if (retried > 0) {
            jdbcTemplate.update("""
                    UPDATE images i
                    SET status = 'ANALYZING', analysis_error = NULL
                    WHERE i.status <> 'ANALYZING'
                      AND EXISTS (
                          SELECT 1 FROM analysis_jobs j
                          WHERE j.image_id = i.id
                            AND (CAST(:modelId AS VARCHAR) IS NULL OR j.model_id = CAST(:modelId AS VARCHAR))
                            AND j.status IN ('PENDING', 'RUNNING')
                      )
                    """, params);
        }
        return retried;
    }

    @Transactional
    public boolean retryJob(Long jobId) {
        AnalysisJob job = jobRepository.findById(jobId)
                .orElseThrow(() -> new NoSuchElementException("任务不存在: " + jobId));
        return requeueJob(job, Instant.now());
    }

    private boolean requeueJob(AnalysisJob job, Instant now) {
        if (jobRepository.findFirstByImageIdAndCapabilityAndModelIdAndStatusIn(
                job.getImage().getId(), job.getCapability(), job.getModelId(), ACTIVE_STATUSES).isPresent()) {
            return false;
        }
        job.setStatus(AnalysisJobStatus.PENDING);
        job.setAttempts(0);
        job.setNextRetryAt(now);
        job.setLockedBy(null);
        job.setLockedUntil(null);
        job.setErrorMessage(null);
        job.setCompletedAt(null);
        job.setUpdatedAt(now);
        jobRepository.save(job);
        Image image = job.getImage();
        image.setStatus("ANALYZING");
        image.setAnalysisError(null);
        imageRepository.save(image);
        return true;
    }

    @Transactional
    public int clearFailed(String modelId) {
        String safeModel = StringUtils.hasText(modelId) ? modelId.trim() : null;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("modelId", safeModel, java.sql.Types.VARCHAR);
        int cleared = jdbcTemplate.update("""
                DELETE FROM analysis_jobs
                WHERE status = 'FAILED'
                  AND (CAST(:modelId AS VARCHAR) IS NULL OR model_id = CAST(:modelId AS VARCHAR))
                """, params);
        if (cleared > 0) {
            reconcileImageStatusesAfterClear();
        }
        return cleared;
    }

    /** Clears all non-running jobs (PENDING, COMPLETED, FAILED) for a given model using bulk SQL. */
    @Transactional
    public int clearModelJobs(String modelId) {
        if (!StringUtils.hasText(modelId)) {
            throw new IllegalArgumentException("模型 ID 不能为空");
        }
        String safeModel = modelId.trim();
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("modelId", safeModel);

        int cleared = jdbcTemplate.update("""
                DELETE FROM analysis_jobs
                WHERE model_id = :modelId
                  AND status <> 'RUNNING'
                """, params);

        if (cleared > 0) {
            jdbcTemplate.update("""
                    DELETE FROM image_embeddings e
                    WHERE e.model_id = :modelId
                      AND e.status = 'PENDING'
                      AND NOT EXISTS (
                          SELECT 1 FROM analysis_jobs j
                          WHERE j.image_id = e.image_id
                            AND j.model_id = :modelId
                            AND j.status IN ('PENDING', 'RUNNING')
                      )
                    """, params);
            reconcileImageStatusesAfterClear();
        }
        return cleared;
    }

    private void reconcileImageStatusesAfterClear() {
        jdbcTemplate.update("""
                UPDATE images i
                SET status = CASE
                        WHEN EXISTS (
                            SELECT 1 FROM analysis_jobs j
                            WHERE j.image_id = i.id AND j.status = 'FAILED'
                        ) THEN 'ERROR'
                        ELSE 'NORMAL'
                    END,
                    analysis_error = CASE
                        WHEN EXISTS (
                            SELECT 1 FROM analysis_jobs j
                            WHERE j.image_id = i.id AND j.status = 'FAILED'
                        ) THEN i.analysis_error
                        ELSE NULL
                    END
                WHERE i.status IN ('ANALYZING', 'ERROR')
                  AND NOT EXISTS (
                      SELECT 1 FROM analysis_jobs j
                      WHERE j.image_id = i.id AND j.status IN ('PENDING', 'RUNNING')
                  )
                """, new MapSqlParameterSource());
    }

    @Transactional
    public boolean setModelPaused(String modelId, boolean paused) {
        settingService.setModelPaused(modelId, paused);
        return paused;
    }

    @Transactional(readOnly = true)
    public ModelJobsResponseDto listJobsByModel(String modelId, String statusFilter, int page, int size) {
        String safeModel = modelId == null ? "" : modelId.trim();
        int safeSize = Math.min(Math.max(1, size), 100);
        AnalysisJobStatus parsedStatus = null;
        if (StringUtils.hasText(statusFilter) && !"ALL".equalsIgnoreCase(statusFilter.trim())) {
            try {
                parsedStatus = AnalysisJobStatus.valueOf(statusFilter.trim().toUpperCase());
            } catch (IllegalArgumentException ignored) {
                parsedStatus = null;
            }
        }

        long pending = jobRepository.countByModelIdAndStatus(safeModel, AnalysisJobStatus.PENDING);
        long running = jobRepository.countByModelIdAndStatus(safeModel, AnalysisJobStatus.RUNNING);
        long succeeded = jobRepository.countByModelIdAndStatus(safeModel, AnalysisJobStatus.COMPLETED);
        long failed = jobRepository.countByModelIdAndStatus(safeModel, AnalysisJobStatus.FAILED);

        long totalElements;
        if (parsedStatus == null) {
            totalElements = pending + running + succeeded + failed;
        } else {
            totalElements = switch (parsedStatus) {
                case PENDING -> pending;
                case RUNNING -> running;
                case COMPLETED -> succeeded;
                case FAILED -> failed;
            };
        }

        int maxPage = totalElements == 0 ? 0 : (int) ((totalElements - 1) / safeSize);
        int safePage = Math.min(Math.max(0, page), maxPage);

        List<ModelJobsResponseDto.JobItemDto> items = jobRepository
                .findRecentByModelId(safeModel, parsedStatus, PageRequest.of(safePage, safeSize))
                .stream()
                .map(j -> {
                    Image img = j.getImage();
                    return new ModelJobsResponseDto.JobItemDto(
                            j.getId(),
                            img.getId(),
                            img.getTitle(),
                            mediaService.buildThumbnailUrl(img.getHash()),
                            j.getCapability(),
                            j.getModelId(),
                            j.getStatus().name(),
                            j.getAttempts(),
                            j.getErrorMessage(),
                            j.getCreatedAt(),
                            j.getUpdatedAt(),
                            j.getCompletedAt()
                    );
                })
                .toList();

        boolean paused = settingService.isModelPaused(safeModel);
        return new ModelJobsResponseDto(
                safeModel,
                paused,
                safePage,
                safeSize,
                totalElements,
                pending,
                running,
                succeeded,
                failed,
                items
        );
    }

    @Transactional(readOnly = true)
    public AnalysisQueueSummaryDto getSummary() {
        long pending = jobRepository.countByStatus(AnalysisJobStatus.PENDING);
        long running = jobRepository.countByStatus(AnalysisJobStatus.RUNNING);
        long failed = jobRepository.countByStatus(AnalysisJobStatus.FAILED);
        List<AnalysisQueueSummaryDto.FailedJobItem> items = jobRepository
                .findTop20ByStatusOrderByUpdatedAtDesc(AnalysisJobStatus.FAILED)
                .stream()
                .map(j -> new AnalysisQueueSummaryDto.FailedJobItem(
                        j.getId(),
                        j.getImage().getId(),
                        j.getImage().getTitle(),
                        j.getCapability(),
                        j.getModelId(),
                        j.getErrorMessage(),
                        j.getUpdatedAt()
                ))
                .toList();
        return new AnalysisQueueSummaryDto(pending, running, failed, items);
    }

    private void enqueueCapability(Image image, String capability, String modelId) {
        if ("VECTORS".equals(capability)) {
            image.getEmbeddings().stream()
                    .filter(e -> modelId.equals(e.getModelId()))
                    .findFirst()
                    .ifPresentOrElse(existing -> {
                        existing.setStatus("PENDING");
                        existing.setErrorMessage(null);
                    }, () -> {
                        ImageEmbedding emb = new ImageEmbedding();
                        emb.setImage(image);
                        emb.setModelId(modelId);
                        emb.setStatus("PENDING");
                        image.getEmbeddings().add(emb);
                    });
        }

        if (jobRepository.findFirstByImageIdAndCapabilityAndModelIdAndStatusIn(
                image.getId(), capability, modelId, ACTIVE_STATUSES).isPresent()) {
            return;
        }

        Instant now = Instant.now();
        AnalysisJob job = new AnalysisJob();
        job.setImage(image);
        job.setCapability(capability);
        job.setModelId(modelId);
        job.setStatus(AnalysisJobStatus.PENDING);
        job.setAttempts(0);
        job.setNextRetryAt(now);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        jobRepository.save(job);

        image.setStatus("ANALYZING");
        image.setAnalysisError(null);
        imageRepository.save(image);
    }
}
