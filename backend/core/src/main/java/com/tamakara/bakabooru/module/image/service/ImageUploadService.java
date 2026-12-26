package com.tamakara.bakabooru.module.image.service;

import com.tamakara.bakabooru.module.analysis.service.AnalysisJobService;
import com.tamakara.bakabooru.module.image.dto.UploadResultDto;
import com.tamakara.bakabooru.module.image.entity.Image;
import com.tamakara.bakabooru.module.image.repository.ImageRepository;
import com.tamakara.bakabooru.module.storage.service.MediaService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ImageUploadService {

    private final ImageRepository imageRepository;
    private final ImageMapper imageMapper;
    private final MediaService mediaService;
    private final AnalysisJobService analysisJobService;
    private final TransactionTemplate transactionTemplate;

    public UploadResultDto upload(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("上传文件不能为空");
        }
        String originalFilename = StringUtils.hasText(file.getOriginalFilename())
                ? Path.of(file.getOriginalFilename()).getFileName().toString()
                : "untitled";

        Path tempFile = Files.createTempFile("upload-", ".tmp");
        try {
            file.transferTo(tempFile);
            String hash = mediaService.sha256(tempFile);

            Optional<UploadResultDto> existing = findExistingDuplicate(hash);
            if (existing.isPresent()) {
                return existing.get();
            }

            ImageInfo info = new ImageInfo(tempFile);
            if (info.isAnimated()) {
                throw new IllegalArgumentException("暂不支持动图文件");
            }

            mediaService.storeOriginalAndThumbnail(tempFile, hash, file.getContentType());

            try {
                return transactionTemplate.execute(status -> {
                    Image image = new Image();
                    image.setTitle(stripExtension(originalFilename));
                    image.setFileName(originalFilename);
                    image.setExtension(info.getExtension());
                    image.setSize(info.getSize());
                    image.setWidth(info.getWidth());
                    image.setHeight(info.getHeight());
                    image.setHash(hash);
                    image.setStatus("NORMAL");
                    Image saved = imageRepository.saveAndFlush(image);

                    analysisJobService.enqueueActiveModels(saved);
                    return new UploadResultDto("CREATED", imageMapper.toDto(saved));
                });
            } catch (DataIntegrityViolationException ex) {
                // Concurrent upload of an identical file hit images_hash_key: treat cleanly as DUPLICATE.
                return findExistingDuplicate(hash).orElseThrow(() -> ex);
            }
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private Optional<UploadResultDto> findExistingDuplicate(String hash) {
        return transactionTemplate.execute(status -> imageRepository.findByHash(hash)
                .map(img -> new UploadResultDto("DUPLICATE", imageMapper.toDto(img))));
    }

    private String stripExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(0, dot) : filename;
    }
}
