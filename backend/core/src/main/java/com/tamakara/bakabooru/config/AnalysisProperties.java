package com.tamakara.bakabooru.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Data
@Configuration
@ConfigurationProperties(prefix = "app.analysis")
public class AnalysisProperties {
    private long pollIntervalMs = 1000;
    private long initialDelayMs = 2000;
    private long heartbeatIntervalMs = 30000;
    private Duration lockDuration = Duration.ofMinutes(5);
    private int workerThreads = 4;
    private int batchSize = 16;
    private int maxAttempts = 5;
    private long retryBaseDelaySeconds = 15;
    private long retryMaxDelaySeconds = 900;
}
