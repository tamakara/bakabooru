package com.tamakara.bakabooru.module.storage.service;

import com.tamakara.bakabooru.config.StorageProperties;
import com.tamakara.bakabooru.module.auth.service.AuthService;
import com.tamakara.bakabooru.module.storage.spi.ObjectStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.coobird.thumbnailator.Thumbnails;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

/**
 * High-level media facade built atop ObjectStorage (handles sharded keys, thumbnails, SHA-256, and signed URLs).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaService {

    private static final long BUCKET_SECONDS = 6L * 3600;

    private final ObjectStorage objectStorage;
    private final StorageProperties properties;
    private final AuthService authService;

    public String originalKey(String hash) {
        validateHash(hash);
        return "original/" + hash.substring(0, 2) + "/" + hash;
    }

    public String thumbnailKey(String hash) {
        validateHash(hash);
        return "thumbnail/" + hash.substring(0, 2) + "/" + hash + "." + properties.getThumbnailFormat();
    }

    public boolean originalExists(String hash) {
        return objectStorage.exists(originalKey(hash));
    }

    public ObjectStorage.StoredObject openOriginal(String hash) throws IOException {
        return objectStorage.open(originalKey(hash));
    }

    public ObjectStorage.StoredObject openThumbnail(String hash) throws IOException {
        String thumbKey = thumbnailKey(hash);
        if (objectStorage.exists(thumbKey)) {
            return objectStorage.open(thumbKey);
        }
        // Lazily generate & cache thumbnail on first access (e.g. migrated images without thumbnails)
        Path tempOrig = Files.createTempFile("orig-" + hash + "-", ".tmp");
        Path tempThumb = Files.createTempFile("thumb-" + hash + "-", "." + properties.getThumbnailFormat());
        try {
            try (ObjectStorage.StoredObject orig = objectStorage.open(originalKey(hash));
                 InputStream in = orig.stream()) {
                Files.copy(in, tempOrig, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            Thumbnails.of(tempOrig.toFile())
                    .size(properties.getThumbnailMaxSize(), properties.getThumbnailMaxSize())
                    .outputFormat(properties.getThumbnailFormat())
                    .outputQuality(properties.getThumbnailQuality())
                    .toFile(tempThumb.toFile());
            objectStorage.put(thumbKey, tempThumb, "image/jpeg");
            return objectStorage.open(thumbKey);
        } catch (Exception ex) {
            log.warn("Lazy thumbnail generation failed for {}, falling back to original: {}", hash, ex.getMessage());
            return objectStorage.open(originalKey(hash));
        } finally {
            Files.deleteIfExists(tempOrig);
            Files.deleteIfExists(tempThumb);
        }
    }

    public byte[] readOriginalBytes(String hash) throws IOException {
        return objectStorage.readBytes(originalKey(hash));
    }

    /**
     * Writes the original file once and generates + writes its thumbnail directly to ObjectStorage.
     */
    public void storeOriginalAndThumbnail(Path sourceFile, String hash, String contentType) throws IOException {
        String resolvedContentType = contentType != null ? contentType : Files.probeContentType(sourceFile);
        objectStorage.put(originalKey(hash), sourceFile, resolvedContentType);

        Path tempThumb = Files.createTempFile("thumb-" + hash + "-", "." + properties.getThumbnailFormat());
        try {
            Thumbnails.of(sourceFile.toFile())
                    .size(properties.getThumbnailMaxSize(), properties.getThumbnailMaxSize())
                    .outputFormat(properties.getThumbnailFormat())
                    .outputQuality(properties.getThumbnailQuality())
                    .toFile(tempThumb.toFile());
            objectStorage.put(thumbnailKey(hash), tempThumb, "image/jpeg");
        } catch (Exception ex) {
            log.warn("Thumbnail generation failed for {}, storing original as thumbnail: {}", hash, ex.getMessage());
            objectStorage.put(thumbnailKey(hash), sourceFile, resolvedContentType);
        } finally {
            Files.deleteIfExists(tempThumb);
        }
    }

    public void deleteImageFiles(String hash) {
        objectStorage.delete(originalKey(hash));
        objectStorage.delete(thumbnailKey(hash));
    }

    public void deleteImageFilesBatch(java.util.Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) {
            return;
        }
        java.util.List<String> keys = new java.util.ArrayList<>(hashes.size() * 2);
        for (String hash : hashes) {
            if (hash != null && !hash.isBlank()) {
                keys.add(originalKey(hash));
                keys.add(thumbnailKey(hash));
            }
        }
        objectStorage.deleteBatch(keys);
    }

    public String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int read;
            while ((read = in.read(buf)) != -1) {
                md.update(buf, 0, read);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (IOException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new RuntimeException("计算 SHA-256 失败", ex);
        }
    }

    public String buildThumbnailUrl(String hash) {
        long exp = bucketedExpiry();
        String sig = authService.signMedia("thumbnail", hash, exp);
        return "/api/media/thumbnail/" + hash + "?exp=" + exp + "&sig=" + sig;
    }

    public String buildOriginalUrl(String hash, Long id, String title, String extension) {
        long exp = bucketedExpiry();
        String sig = authService.signMedia("original", hash, exp);
        String filename = (id != null ? id + "_" : "") + (title != null ? title : hash) + "." + (extension != null ? extension : "bin");
        String encodedName = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        return "/api/media/original/" + hash + "?exp=" + exp + "&sig=" + sig + "&name=" + encodedName;
    }

    private long bucketedExpiry() {
        long target = Instant.now().getEpochSecond() + properties.getSignedUrlTtlHours() * 3600L;
        return ((target / BUCKET_SECONDS) + 1) * BUCKET_SECONDS;
    }

    private void validateHash(String hash) {
        if (hash == null || !hash.matches("[a-fA-F0-9]{16,128}")) {
            throw new IllegalArgumentException("非法哈希标识");
        }
    }
}
