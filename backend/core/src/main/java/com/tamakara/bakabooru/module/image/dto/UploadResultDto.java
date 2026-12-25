package com.tamakara.bakabooru.module.image.dto;

public record UploadResultDto(
        String status, // CREATED | DUPLICATE
        ImageDto image
) {
}
