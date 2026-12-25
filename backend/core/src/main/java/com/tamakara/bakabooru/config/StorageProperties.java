package com.tamakara.bakabooru.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "app.storage")
public class StorageProperties {
    private String type = "local"; // s3 | local
    private int thumbnailMaxSize = 1024;
    private double thumbnailQuality = 0.85;
    private String thumbnailFormat = "jpg";
    private int signedUrlTtlHours = 12;

    private Local local = new Local();
    private S3 s3 = new S3();

    @Data
    public static class Local {
        private String rootDir = "./data/media";
    }

    @Data
    public static class S3 {
        private String endpoint = "http://minio:9000";
        private String accessKey = "bakabooru";
        private String secretKey = "bakabooru_secret";
        private String bucket = "assets";
        private String region = "";
    }
}
