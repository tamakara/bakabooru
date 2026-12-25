package com.tamakara.bakabooru.module.image.dto;

import java.util.List;

public record ImageThumbnailDto(
        Long id,
        String title,
        String extension,
        Integer width,
        Integer height,
        String status,
        String thumbnailUrl,
        String imageUrl,
        Double score,
        List<String> indexedModelIds
) {
}
