package com.tamakara.bakabooru.module.image.entity;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class ImageEmbeddingId implements Serializable {
    private Long image;
    private String modelId;
}
