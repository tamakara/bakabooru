package com.tamakara.bakabooru.module.storage.impl;

import com.tamakara.bakabooru.config.StorageProperties;
import com.tamakara.bakabooru.module.storage.spi.ObjectStorage;
import io.minio.*;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.DeleteError;
import io.minio.messages.DeleteObject;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.NoSuchElementException;

/**
 * S3-compatible object storage adapter (MinIO, RustFS, Aliyun OSS, Cloudflare R2, AWS S3).
 * Buckets are kept strictly private; browser access is served via signed MediaController streams.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class S3ObjectStorage implements ObjectStorage {

    private final StorageProperties properties;
    private MinioClient client;
    private String bucket;

    @PostConstruct
    void init() {
        StorageProperties.S3 cfg = properties.getS3();
        this.bucket = cfg.getBucket();
        MinioClient.Builder builder = MinioClient.builder()
                .endpoint(cfg.getEndpoint())
                .credentials(cfg.getAccessKey(), cfg.getSecretKey());
        if (StringUtils.hasText(cfg.getRegion())) {
            builder.region(cfg.getRegion());
        }
        this.client = builder.build();
        ensurePrivateBucket();
        log.info("ObjectStorage initialized: S3 (endpoint={}, bucket={})", cfg.getEndpoint(), bucket);
    }

    private void ensurePrivateBucket() {
        try {
            boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                log.info("Created private S3 bucket: {}", bucket);
            }
        } catch (Exception ex) {
            throw new IllegalStateException("初始化 S3 存储桶失败: " + ex.getMessage(), ex);
        }
    }

    @Override
    public void put(String key, Path file, String contentType) throws IOException {
        try {
            client.uploadObject(UploadObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .filename(file.toAbsolutePath().toString())
                    .contentType(safeContentType(contentType))
                    .build());
        } catch (Exception ex) {
            throw new IOException("S3 上传对象失败 [" + key + "]: " + ex.getMessage(), ex);
        }
    }

    @Override
    public void put(String key, InputStream stream, long size, String contentType) throws IOException {
        try {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(stream, size, -1)
                    .contentType(safeContentType(contentType))
                    .build());
        } catch (Exception ex) {
            throw new IOException("S3 写入对象流失败 [" + key + "]: " + ex.getMessage(), ex);
        }
    }

    @Override
    public StoredObject open(String key) throws IOException {
        try {
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .build());
            InputStream stream = client.getObject(GetObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .build());
            return new StoredObject(stream, stat.size(), safeContentType(stat.contentType()));
        } catch (ErrorResponseException ex) {
            if ("NoSuchKey".equals(ex.errorResponse().code())) {
                throw new NoSuchElementException("对象不存在: " + key);
            }
            throw new IOException("S3 读取对象失败 [" + key + "]: " + ex.getMessage(), ex);
        } catch (Exception ex) {
            throw new IOException("S3 读取对象失败 [" + key + "]: " + ex.getMessage(), ex);
        }
    }

    @Override
    public byte[] readBytes(String key) throws IOException {
        try (InputStream stream = client.getObject(GetObjectArgs.builder()
                .bucket(bucket)
                .object(key)
                .build())) {
            return stream.readAllBytes();
        } catch (ErrorResponseException ex) {
            if ("NoSuchKey".equals(ex.errorResponse().code())) {
                throw new NoSuchElementException("对象不存在: " + key);
            }
            throw new IOException("S3 读取对象失败 [" + key + "]: " + ex.getMessage(), ex);
        } catch (Exception ex) {
            throw new IOException("S3 读取对象失败 [" + key + "]: " + ex.getMessage(), ex);
        }
    }

    @Override
    public boolean exists(String key) {
        try {
            client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
            return true;
        } catch (ErrorResponseException ex) {
            if ("NoSuchKey".equals(ex.errorResponse().code())) {
                return false;
            }
            throw new RuntimeException("S3 检查对象失败 [" + key + "]: " + ex.getMessage(), ex);
        } catch (Exception ex) {
            throw new RuntimeException("S3 检查对象失败 [" + key + "]: " + ex.getMessage(), ex);
        }
    }

    @Override
    public void delete(String key) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception ex) {
            log.warn("Failed to delete S3 object {}: {}", key, ex.getMessage());
        }
    }

    @Override
    public void deleteBatch(java.util.Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        java.util.List<DeleteObject> batch = new java.util.ArrayList<>(Math.min(keys.size(), 1000));
        for (String key : keys) {
            batch.add(new DeleteObject(key));
            if (batch.size() >= 1000) {
                executeRemoveBatch(batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            executeRemoveBatch(batch);
        }
    }

    private void executeRemoveBatch(java.util.List<DeleteObject> objects) {
        try {
            Iterable<Result<DeleteError>> results = client.removeObjects(
                    RemoveObjectsArgs.builder().bucket(bucket).objects(objects).build()
            );
            for (Result<DeleteError> result : results) {
                DeleteError err = result.get();
                if (err != null && !"NoSuchKey".equals(err.code())) {
                    log.warn("Failed to batch-delete S3 object {}: {}", err.objectName(), err.message());
                }
            }
        } catch (Exception ex) {
            log.warn("Failed to batch-delete S3 objects: {}", ex.getMessage());
        }
    }

    private String safeContentType(String ct) {
        return StringUtils.hasText(ct) ? ct : "application/octet-stream";
    }
}
