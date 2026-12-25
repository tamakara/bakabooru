package com.tamakara.bakabooru.module.image.dto;

public record ImageTagDto(
        Long id,
        String name,
        String type,
        Double score,
        String sourceType
) {
}
