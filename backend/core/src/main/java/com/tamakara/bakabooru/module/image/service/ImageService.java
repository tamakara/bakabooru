package com.tamakara.bakabooru.module.image.service;

import com.tamakara.bakabooru.module.image.dto.ImageDto;
import com.tamakara.bakabooru.module.image.entity.Image;
import com.tamakara.bakabooru.module.image.entity.ImageTagRelation;
import com.tamakara.bakabooru.module.image.entity.Tag;
import com.tamakara.bakabooru.module.image.repository.ImageRepository;
import com.tamakara.bakabooru.module.storage.service.MediaService;
import com.tamakara.bakabooru.module.storage.spi.ObjectStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
@RequiredArgsConstructor
public class ImageService {

    private final ImageRepository imageRepository;
    private final ImageMapper imageMapper;
    private final TagService tagService;
    private final MediaService mediaService;
    private final NamedParameterJdbcTemplate jdbcTemplate;

    @Transactional
    public ImageDto getImage(Long id) {
        Image image = findOrThrow(id);
        image.setViewCount(image.getViewCount() + 1);
        return imageMapper.toDto(imageRepository.save(image));
    }

    @Transactional
    public ImageDto updateTitle(Long id, String title) {
        if (!StringUtils.hasText(title)) {
            throw new IllegalArgumentException("标题不能为空");
        }
        Image image = findOrThrow(id);
        image.setTitle(title.trim());
        image.setUpdatedAt(Instant.now());
        return imageMapper.toDto(imageRepository.save(image));
    }

    @Transactional
    public ImageDto addTag(Long imageId, Long tagId, String tagName) {
        Image image = findOrThrow(imageId);
        Tag tag = tagId != null ? tagService.getById(tagId) : tagService.getOrCreateManualTag(tagName);
        image.getTagRelations().stream()
                .filter(rel -> rel.getTag() != null && rel.getTag().getId().equals(tag.getId()))
                .findFirst()
                .ifPresentOrElse(rel -> {
                    rel.setSourceType("MANUAL");
                    rel.setScore(1.0);
                }, () -> image.getTagRelations().add(new ImageTagRelation(image, tag, 1.0, "MANUAL")));
        image.setUpdatedAt(Instant.now());
        return imageMapper.toDto(imageRepository.save(image));
    }

    @Transactional
    public ImageDto removeTag(Long imageId, Long tagId) {
        Image image = findOrThrow(imageId);
        image.getTagRelations().removeIf(rel -> rel.getTag() != null && rel.getTag().getId().equals(tagId));
        image.setUpdatedAt(Instant.now());
        return imageMapper.toDto(imageRepository.save(image));
    }

    @Transactional
    public void deleteImage(Long id) {
        Image image = findOrThrow(id);
        String hash = image.getHash();
        jdbcTemplate.update(
                "DELETE FROM images WHERE id = :id",
                new MapSqlParameterSource("id", id)
        );
        deleteFilesAfterCommit(List.of(hash));
    }

    @Transactional
    public void deleteBatch(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        MapSqlParameterSource params = new MapSqlParameterSource("ids", ids);
        List<String> hashes = jdbcTemplate.queryForList(
                "SELECT hash FROM images WHERE id IN (:ids)",
                params,
                String.class
        );
        if (hashes.isEmpty()) {
            return;
        }
        jdbcTemplate.update("DELETE FROM images WHERE id IN (:ids)", params);
        deleteFilesAfterCommit(hashes);
    }

    private void deleteFilesAfterCommit(List<String> hashes) {
        if (hashes == null || hashes.isEmpty()) {
            return;
        }
        Runnable cleanup = () -> Thread.ofVirtual()
                .name("s3-delete-cleanup")
                .start(() -> mediaService.deleteImageFilesBatch(hashes));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cleanup.run();
                }
            });
        } else {
            cleanup.run();
        }
    }

    @Transactional(readOnly = true)
    public void streamZip(List<Long> ids, OutputStream outputStream) throws IOException {
        List<Image> images = imageRepository.findAllById(ids);
        try (ZipOutputStream zos = new ZipOutputStream(outputStream)) {
            for (Image image : images) {
                if (!mediaService.originalExists(image.getHash())) {
                    continue;
                }
                try (ObjectStorage.StoredObject obj = mediaService.openOriginal(image.getHash())) {
                    String safeTitle = image.getTitle().replaceAll("[\\\\/:*?\"<>|]", "_");
                    String entryName = image.getId() + "_" + safeTitle + "." + image.getExtension();
                    zos.putNextEntry(new ZipEntry(entryName));
                    obj.stream().transferTo(zos);
                    zos.closeEntry();
                }
            }
        }
    }

    private Image findOrThrow(Long id) {
        return imageRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("图片不存在: " + id));
    }
}
