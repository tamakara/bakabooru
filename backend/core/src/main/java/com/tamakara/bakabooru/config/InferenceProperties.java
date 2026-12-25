package com.tamakara.bakabooru.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "app.inference")
public class InferenceProperties {
    private String url = "http://inference:8000";
    private int searchTimeoutMs = 10000;
    private int analysisTimeoutMs = 120000;
}
