package com.tamakara.bakabooru.module.image.service;

import com.tamakara.bakabooru.module.image.dto.ImageDto;
import com.tamakara.bakabooru.module.image.dto.ImageTagDto;
import com.tamakara.bakabooru.module.image.entity.Image;
import com.tamakara.bakabooru.module.storage.service.MediaService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

@Component
@RequiredArgsConstructor
public class ImageMapper {

    private final MediaService mediaService;

    public ImageDto toDto(Image image) {
        List<ImageTagDto> tags = image.getTagRelations().stream()
                .filter(rel -> rel.getTag() != null)
                .map(rel -> new ImageTagDto(
                        rel.getTag().getId(),
                        rel.getTag().getName(),
                        rel.getTag().getType(),
                        rel.getScore(),
                        rel.getSourceType()
                ))
                .sorted(Comparator.comparing(ImageTagDto::score).reversed())
                .toList();

        List<String> indexedModelIds = image.getEmbeddings().stream()
                .filter(e -> "READY".equals(e.getStatus()))
                .map(e -> e.getModelId())
                .sorted()
                .toList();

        return new ImageDto(
                image.getId(),
                image.getTitle(),
                image.getFileName(),
                image.getExtension(),
                image.getSize(),
                image.getWidth(),
                image.getHeight(),
                image.getHash(),
                image.getStatus(),
                image.getViewCount(),
                image.getAnalysisError(),
                mediaService.buildThumbnailUrl(image.getHash()),
                mediaService.buildOriginalUrl(image.getHash(), image.getId(), image.getTitle(), image.getExtension()),
                tags,
                indexedModelIds,
                image.getCreatedAt(),
                image.getUpdatedAt()
        );
    }
}
