package com.tamakara.bakabooru.module.analysis.dto;

import java.time.Instant;
import java.util.List;

public record AnalysisQueueSummaryDto(
        long pendingCount,
        long runningCount,
        long failedCount,
        List<FailedJobItem> failedJobs
) {
    public record FailedJobItem(
            Long id,
            Long imageId,
            String imageTitle,
            String capability,
            String modelId,
            String errorMessage,
            Instant updatedAt
    ) {
    }
}
