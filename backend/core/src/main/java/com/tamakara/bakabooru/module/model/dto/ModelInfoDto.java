package com.tamakara.bakabooru.module.model.dto;

import java.util.List;

public record ModelInfoDto(
        String id,
        String name,
        String type,
        Integer dimension,
        String description,
        List<String> languages,
        String vramHint,
        String huggingFaceUrl,
        String state,
        boolean loaded,
        String loadState,
        String loadError,
        boolean active,
        double downloadProgress,
        long downloadedBytes,
        long totalBytes,
        String currentFile,
        String errorMessage,
        long indexedImageCount,
        long totalImageCount
) {
}
