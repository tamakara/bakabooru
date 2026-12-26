package com.tamakara.bakabooru.module.storage.spi;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/**
 * Storage port decoupling core business logic from underlying object storage implementations (S3 / local disk).
 */
public interface ObjectStorage {

    void put(String key, Path file, String contentType) throws IOException;

    void put(String key, InputStream stream, long size, String contentType) throws IOException;

    StoredObject open(String key) throws IOException;

    default byte[] readBytes(String key) throws IOException {
        try (StoredObject obj = open(key)) {
            return obj.stream().readAllBytes();
        }
    }

    boolean exists(String key);

    void delete(String key);

    default void deleteBatch(java.util.Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        for (String key : keys) {
            delete(key);
        }
    }

    record StoredObject(InputStream stream, long size, String contentType) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            if (stream != null) {
                stream.close();
            }
        }
    }
}
