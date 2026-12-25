package com.tamakara.bakabooru.module.image.repository;

import com.tamakara.bakabooru.module.image.entity.Image;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ImageRepository extends JpaRepository<Image, Long> {

    Optional<Image> findByHash(String hash);

    @Query("""
            SELECT i FROM Image i
            WHERE NOT EXISTS (
                SELECT 1 FROM ImageEmbedding e
                WHERE e.image.id = i.id AND e.modelId = :modelId AND e.status = 'READY'
            )
            ORDER BY i.id ASC
            """)
    List<Image> findMissingEmbeddingForModel(@Param("modelId") String modelId);

    @Query("""
            SELECT COUNT(i) FROM Image i
            WHERE EXISTS (
                SELECT 1 FROM ImageEmbedding e
                WHERE e.image.id = i.id AND e.modelId = :modelId AND e.status = 'READY'
            )
            """)
    long countIndexedForModel(@Param("modelId") String modelId);

    @Query("""
            SELECT i FROM Image i
            WHERE NOT EXISTS (
                SELECT 1 FROM ImageTagRelation r
                WHERE r.image.id = i.id AND r.sourceType = 'AI'
            )
            ORDER BY i.id ASC
            """)
    List<Image> findImagesWithoutAiTags();

    @Query("""
            SELECT COUNT(i) FROM Image i
            WHERE EXISTS (
                SELECT 1 FROM ImageTagRelation r
                WHERE r.image.id = i.id AND r.sourceType = 'AI'
            )
            """)
    long countImagesWithAiTags();
}
