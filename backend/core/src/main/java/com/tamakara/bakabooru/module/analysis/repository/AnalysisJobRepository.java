package com.tamakara.bakabooru.module.analysis.repository;

import com.tamakara.bakabooru.module.analysis.entity.AnalysisJob;
import com.tamakara.bakabooru.module.analysis.entity.AnalysisJobStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AnalysisJobRepository extends JpaRepository<AnalysisJob, Long> {

    long countByStatus(AnalysisJobStatus status);

    @Query("""
            SELECT j.modelId, j.status, COUNT(j)
            FROM AnalysisJob j
            WHERE j.status IN :statuses
            GROUP BY j.modelId, j.status
            """)
    List<Object[]> countGroupedByModelAndStatus(@Param("statuses") List<AnalysisJobStatus> statuses);

    List<AnalysisJob> findTop20ByStatusOrderByUpdatedAtDesc(AnalysisJobStatus status);

    List<AnalysisJob> findByStatus(AnalysisJobStatus status);

    List<AnalysisJob> findByModelIdAndStatus(String modelId, AnalysisJobStatus status);

    long countByModelIdAndStatus(String modelId, AnalysisJobStatus status);

    @Query("""
            SELECT j FROM AnalysisJob j
            JOIN FETCH j.image
            WHERE j.modelId = :modelId
              AND (:status IS NULL OR j.status = :status)
            ORDER BY
              CASE j.status
                WHEN com.tamakara.bakabooru.module.analysis.entity.AnalysisJobStatus.RUNNING THEN 0
                WHEN com.tamakara.bakabooru.module.analysis.entity.AnalysisJobStatus.PENDING THEN 1
                WHEN com.tamakara.bakabooru.module.analysis.entity.AnalysisJobStatus.FAILED THEN 2
                ELSE 3
              END ASC,
              j.updatedAt DESC,
              j.id DESC
            """)
    List<AnalysisJob> findRecentByModelId(
            @Param("modelId") String modelId,
            @Param("status") AnalysisJobStatus status,
            org.springframework.data.domain.Pageable pageable
    );

    Optional<AnalysisJob> findFirstByImageIdAndCapabilityAndModelIdAndStatusIn(
            Long imageId, String capability, String modelId, List<AnalysisJobStatus> statuses
    );

    boolean existsByImageIdAndStatusIn(Long imageId, List<AnalysisJobStatus> statuses);

    Optional<AnalysisJob> findFirstByImageIdOrderByUpdatedAtDesc(Long imageId);

    @Query(value = """
            WITH head AS (
                SELECT capability, model_id
                FROM analysis_jobs
                WHERE (status = 'PENDING' AND next_retry_at <= :now)
                   OR (status = 'RUNNING' AND locked_until < :now)
                ORDER BY next_retry_at ASC, created_at ASC
                LIMIT 1
                FOR UPDATE SKIP LOCKED
            )
            SELECT j.*
            FROM analysis_jobs j
            JOIN head h ON j.capability = h.capability AND j.model_id = h.model_id
            WHERE (j.status = 'PENDING' AND j.next_retry_at <= :now)
               OR (j.status = 'RUNNING' AND j.locked_until < :now)
            ORDER BY j.next_retry_at ASC, j.created_at ASC
            LIMIT :limit
            FOR UPDATE OF j SKIP LOCKED
            """, nativeQuery = true)
    List<AnalysisJob> findNextClaimableBatch(
            @Param("now") Instant now,
            @Param("limit") int limit
    );

    @Query(value = """
            WITH head AS (
                SELECT capability, model_id
                FROM analysis_jobs
                WHERE ((status = 'PENDING' AND next_retry_at <= :now)
                    OR (status = 'RUNNING' AND locked_until < :now))
                  AND model_id NOT IN (:excludedModels)
                ORDER BY next_retry_at ASC, created_at ASC
                LIMIT 1
                FOR UPDATE SKIP LOCKED
            )
            SELECT j.*
            FROM analysis_jobs j
            JOIN head h ON j.capability = h.capability AND j.model_id = h.model_id
            WHERE ((j.status = 'PENDING' AND j.next_retry_at <= :now)
                OR (j.status = 'RUNNING' AND j.locked_until < :now))
              AND j.model_id NOT IN (:excludedModels)
            ORDER BY j.next_retry_at ASC, j.created_at ASC
            LIMIT :limit
            FOR UPDATE OF j SKIP LOCKED
            """, nativeQuery = true)
    List<AnalysisJob> findNextClaimableBatchExcluding(
            @Param("now") Instant now,
            @Param("excludedModels") Collection<String> excludedModels,
            @Param("limit") int limit
    );

    @Modifying
    @Query("""
            UPDATE AnalysisJob j
            SET j.lockedUntil = :lockedUntil, j.updatedAt = :now
            WHERE j.status = :status AND j.lockedBy = :workerId
            """)
    int extendWorkerLocks(
            @Param("workerId") String workerId,
            @Param("status") AnalysisJobStatus status,
            @Param("lockedUntil") Instant lockedUntil,
            @Param("now") Instant now
    );
}
