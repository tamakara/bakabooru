package com.tamakara.bakabooru.module.storage.controller;

import com.tamakara.bakabooru.module.auth.service.AuthService;
import com.tamakara.bakabooru.module.storage.service.MediaService;
import com.tamakara.bakabooru.module.storage.spi.ObjectStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/media")
@RequiredArgsConstructor
public class MediaController {

    private final MediaService mediaService;
    private final AuthService authService;

    @GetMapping("/thumbnail/{hash}")
    public ResponseEntity<Resource> thumbnail(
            @PathVariable String hash,
            @RequestParam(defaultValue = "0") long exp,
            @RequestParam(defaultValue = "") String sig
    ) throws IOException {
        if (!authService.verifyMediaSignature("thumbnail", hash, exp, sig)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无效或已过期的访问签名");
        }
        try {
            ObjectStorage.StoredObject obj = mediaService.openThumbnail(hash);
            return buildMediaResponse(obj, "thumb-" + hash, null);
        } catch (NoSuchElementException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "图片不存在", ex);
        }
    }

    @GetMapping("/original/{hash}")
    public ResponseEntity<Resource> original(
            @PathVariable String hash,
            @RequestParam(defaultValue = "0") long exp,
            @RequestParam(defaultValue = "") String sig,
            @RequestParam(required = false) String name
    ) throws IOException {
        if (!authService.verifyMediaSignature("original", hash, exp, sig)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无效或已过期的访问签名");
        }
        try {
            ObjectStorage.StoredObject obj = mediaService.openOriginal(hash);
            return buildMediaResponse(obj, "orig-" + hash, name);
        } catch (NoSuchElementException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "图片不存在", ex);
        }
    }

    private ResponseEntity<Resource> buildMediaResponse(ObjectStorage.StoredObject obj, String etag, String filename) {
        MediaType mediaType;
        try {
            mediaType = StringUtils.hasText(obj.contentType())
                    ? MediaType.parseMediaType(obj.contentType())
                    : MediaType.APPLICATION_OCTET_STREAM;
        } catch (InvalidMediaTypeException ignored) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(mediaType)
                .eTag("\"" + etag + "\"")
                .cacheControl(CacheControl.maxAge(6, TimeUnit.HOURS).cachePrivate());
        if (obj.size() >= 0) {
            builder.contentLength(obj.size());
        }
        if (StringUtils.hasText(filename)) {
            ContentDisposition disposition = ContentDisposition.inline()
                    .filename(filename, StandardCharsets.UTF_8)
                    .build();
            builder.header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
        }
        return builder.body(new InputStreamResource(obj.stream()));
    }
}
