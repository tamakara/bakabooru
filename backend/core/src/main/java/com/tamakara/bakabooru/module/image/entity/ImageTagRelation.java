package com.tamakara.bakabooru.module.image.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "image_tag_relation", uniqueConstraints = @UniqueConstraint(columnNames = {"image_id", "tag_id"}))
public class ImageTagRelation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "image_id", nullable = false)
    private Image image;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tag_id", nullable = false)
    private Tag tag;

    @Column(nullable = false)
    private Double score = 1.0;

    @Column(name = "source_type", nullable = false)
    private String sourceType = "MANUAL";

    public ImageTagRelation(Image image, Tag tag, Double score, String sourceType) {
        this.image = image;
        this.tag = tag;
        this.score = score;
        this.sourceType = sourceType;
    }
}
