package com.tamakara.bakabooru.module.image.dto;

import java.time.Instant;
import java.util.List;

public record ImageDto(
        Long id,
        String title,
        String fileName,
        String extension,
        Long size,
        Integer width,
        Integer height,
        String hash,
        String status,
        Long viewCount,
        String analysisError,
        String thumbnailUrl,
        String imageUrl,
        List<ImageTagDto> tags,
        List<String> indexedModelIds,
        Instant createdAt,
        Instant updatedAt
) {
}
