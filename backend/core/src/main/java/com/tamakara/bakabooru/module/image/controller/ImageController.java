package com.tamakara.bakabooru.module.image.controller;

import com.tamakara.bakabooru.module.image.dto.ImageDto;
import com.tamakara.bakabooru.module.image.dto.UploadResultDto;
import com.tamakara.bakabooru.module.image.service.ImageService;
import com.tamakara.bakabooru.module.image.service.ImageUploadService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/images")
@RequiredArgsConstructor
public class ImageController {

    private final ImageService imageService;
    private final ImageUploadService uploadService;

    @PostMapping(path = "/upload", consumes = "multipart/form-data")
    public UploadResultDto upload(@RequestPart("file") MultipartFile file) throws IOException {
        return uploadService.upload(file);
    }

    @GetMapping("/{id}")
    public ImageDto get(@PathVariable Long id) {
        return imageService.getImage(id);
    }

    @PutMapping("/{id}")
    public ImageDto update(@PathVariable Long id, @RequestBody Map<String, String> body) {
        return imageService.updateTitle(id, body == null ? null : body.get("title"));
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        imageService.deleteImage(id);
    }

    @PostMapping("/{id}/tags")
    public ImageDto addTag(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Long tagId = body != null && body.get("tagId") != null ? Long.valueOf(body.get("tagId").toString()) : null;
        String name = body != null && body.get("name") != null ? body.get("name").toString() : null;
        return imageService.addTag(id, tagId, name);
    }

    @DeleteMapping("/{id}/tags/{tagId}")
    public ImageDto removeTag(@PathVariable Long id, @PathVariable Long tagId) {
        return imageService.removeTag(id, tagId);
    }

    @PostMapping("/batch/delete")
    public void batchDelete(@RequestBody List<Long> ids) {
        imageService.deleteBatch(ids);
    }

    @PostMapping("/batch/download")
    public void batchDownload(@RequestBody List<Long> ids, HttpServletResponse response) throws IOException {
        response.setContentType("application/zip");
        response.setHeader("Content-Disposition", "attachment; filename=\"assets.zip\"");
        imageService.streamZip(ids, response.getOutputStream());
    }
}
