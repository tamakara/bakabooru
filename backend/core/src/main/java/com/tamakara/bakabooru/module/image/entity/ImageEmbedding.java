package com.tamakara.bakabooru.module.image.entity;

import com.tamakara.bakabooru.config.VectorConverter;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnTransformer;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "image_embeddings")
@IdClass(ImageEmbeddingId.class)
public class ImageEmbedding {

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "image_id", nullable = false)
    private Image image;

    @Id
    @Column(name = "model_id", nullable = false)
    private String modelId;

    @Convert(converter = VectorConverter.class)
    @Column(columnDefinition = "vector")
    @ColumnTransformer(write = "?::vector")
    private double[] embedding;

    @Column(nullable = false)
    private String status = "PENDING";

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "computed_at")
    private Instant computedAt;
}
