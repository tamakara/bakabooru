package com.tamakara.bakabooru.module.model.dto;

import java.util.List;

public record BootstrapStatusDto(
        String phase,
        boolean ready,
        boolean hasHfToken,
        String error,
        List<BootstrapModelItemDto> models
) {
    public record BootstrapModelItemDto(
            String id,
            String name,
            String type,
            String vramHint,
            String huggingFaceUrl,
            boolean requiresAuth,
            String state,
            String loadState,
            boolean loaded,
            double downloadProgress,
            long downloadedBytes,
            long totalBytes,
            String currentFile,
            String errorMessage
    ) {
    }
}
