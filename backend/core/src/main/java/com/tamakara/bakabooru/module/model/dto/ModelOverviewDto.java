package com.tamakara.bakabooru.module.model.dto;

import java.util.List;

public record ModelOverviewDto(
        RuntimeOverviewDto runtime,
        List<ModelCardDto> models
) {
    public record RuntimeOverviewDto(
            String device,
            String gpuName,
            long vramUsedBytes,
            long vramTotalBytes,
            long processRssBytes,
            long totalDiskBytes,
            boolean reachable
    ) {
    }

    public record ModelCardDto(
            String id,
            String name,
            String type,
            Integer dimension,
            boolean requiresAuth,
            String description,
            List<String> languages,
            String vramHint,
            String huggingFaceUrl,
            String state,
            boolean loaded,
            String loadState,
            String loadError,
            boolean active,
            boolean activating,
            double downloadProgress,
            long downloadedBytes,
            long totalBytes,
            String currentFile,
            String errorMessage,
            long diskBytes,
            long runtimeMemoryBytes,
            boolean computing,
            int activeRequests,
            int queuedRequests,
            long pendingJobs,
            long runningJobs,
            long failedJobs,
            long indexedImageCount,
            long totalImageCount
    ) {
    }
}
