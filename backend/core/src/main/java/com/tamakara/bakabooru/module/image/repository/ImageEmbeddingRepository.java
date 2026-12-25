package com.tamakara.bakabooru.module.image.repository;

import com.tamakara.bakabooru.module.image.entity.ImageEmbedding;
import com.tamakara.bakabooru.module.image.entity.ImageEmbeddingId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ImageEmbeddingRepository extends JpaRepository<ImageEmbedding, ImageEmbeddingId> {
    Optional<ImageEmbedding> findByImageIdAndModelId(Long imageId, String modelId);
}
