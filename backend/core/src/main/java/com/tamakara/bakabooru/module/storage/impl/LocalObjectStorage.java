package com.tamakara.bakabooru.module.storage.impl;

import com.tamakara.bakabooru.config.StorageProperties;
import com.tamakara.bakabooru.module.storage.spi.ObjectStorage;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.NoSuchElementException;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.storage.type", havingValue = "local", matchIfMissing = true)
public class LocalObjectStorage implements ObjectStorage {

    private final StorageProperties properties;
    private Path rootPath;

    @PostConstruct
    void init() throws IOException {
        rootPath = Path.of(properties.getLocal().getRootDir()).toAbsolutePath().normalize();
        Files.createDirectories(rootPath);
        log.info("ObjectStorage initialized: LOCAL ({})", rootPath);
    }

    @Override
    public void put(String key, Path file, String contentType) throws IOException {
        Path dest = resolveSafe(key);
        Files.createDirectories(dest.getParent());
        Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public void put(String key, InputStream stream, long size, String contentType) throws IOException {
        Path dest = resolveSafe(key);
        Files.createDirectories(dest.getParent());
        Files.copy(stream, dest, StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public StoredObject open(String key) throws IOException {
        Path path = resolveSafe(key);
        if (!Files.isRegularFile(path)) {
            throw new NoSuchElementException("对象不存在: " + key);
        }
        String ct = Files.probeContentType(path);
        return new StoredObject(
                Files.newInputStream(path),
                Files.size(path),
                ct != null ? ct : "application/octet-stream"
        );
    }

    @Override
    public boolean exists(String key) {
        return Files.isRegularFile(resolveSafe(key));
    }

    @Override
    public void delete(String key) {
        try {
            Files.deleteIfExists(resolveSafe(key));
        } catch (IOException ex) {
            log.warn("Failed to delete local object {}: {}", key, ex.getMessage());
        }
    }

    private Path resolveSafe(String key) {
        String normalized = key == null ? "" : key.replace("\\", "/").replaceAll("^/+", "");
        Path resolved = rootPath.resolve(normalized).normalize();
        if (!resolved.startsWith(rootPath)) {
            throw new IllegalArgumentException("非法对象路径: " + key);
        }
        return resolved;
    }
}
