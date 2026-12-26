package com.tamakara.bakabooru.module.analysis.dto;

import java.time.Instant;
import java.util.List;

public record ModelJobsResponseDto(
        String modelId,
        boolean paused,
        int page,
        int size,
        long totalElements,
        long pendingCount,
        long runningCount,
        long succeededCount,
        long failedCount,
        List<JobItemDto> jobs
) {
    public record JobItemDto(
            Long id,
            Long imageId,
            String imageTitle,
            String thumbnailUrl,
            String capability,
            String modelId,
            String status,
            int attempts,
            String errorMessage,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt
    ) {
    }
}
