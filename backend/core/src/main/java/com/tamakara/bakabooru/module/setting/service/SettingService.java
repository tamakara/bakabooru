package com.tamakara.bakabooru.module.setting.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.tamakara.bakabooru.module.setting.entity.Setting;
import com.tamakara.bakabooru.module.setting.repository.SettingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class SettingService {

    public static final String SITE_TITLE = "app.site-title";
    public static final String ACTIVE_EMBEDDING_ID = "model.active-embedding-id";
    public static final String ACTIVE_TAGGER_ID = "model.active-tagger-id";
    public static final String HF_ENDPOINT = "model.hf-endpoint";
    public static final String HF_TOKEN = "model.hf-token";
    public static final String MODEL_THRESHOLD_PREFIX = "model.threshold.";

    public static final String AUTH_INITIALIZED = "auth.initialized";
    public static final String AUTH_PASSWORD_HASH = "auth.password-hash";
    public static final String AUTH_JWT_SECRET = "auth.jwt-secret";

    private static final Map<String, String> EDITABLE_DEFAULTS = Map.of(
            SITE_TITLE, "智能数字资产管理系统",
            HF_ENDPOINT, "",
            HF_TOKEN, ""
    );

    private final SettingRepository settingRepository;
    private final Cache<String, String> settingsCache;

    public String getValue(String key, String defaultValue) {
        String cached = settingsCache.getIfPresent(key);
        if (cached != null) {
            return cached.isEmpty() ? defaultValue : cached;
        }
        String value = settingRepository.findById(key)
                .map(Setting::getValue)
                .orElse("");
        settingsCache.put(key, value);
        return value.isEmpty() ? defaultValue : value;
    }

    public String getSiteTitle() {
        return getValue(SITE_TITLE, "智能数字资产管理系统");
    }

    public String getActiveEmbeddingId() {
        return getValue(ACTIVE_EMBEDDING_ID, null);
    }

    public String getActiveTaggerId() {
        return getValue(ACTIVE_TAGGER_ID, null);
    }

    public String getHfEndpoint() {
        return getValue(HF_ENDPOINT, "");
    }

    public String getHfToken() {
        return getValue(HF_TOKEN, "");
    }

    public double getModelThreshold(String modelId, double fallback) {
        if (!StringUtils.hasText(modelId)) {
            return fallback;
        }
        String raw = getValue(MODEL_THRESHOLD_PREFIX + modelId, "");
        if (!StringUtils.hasText(raw)) {
            return fallback;
        }
        try {
            double parsed = Double.parseDouble(raw);
            return (Double.isFinite(parsed) && parsed >= 0.0 && parsed <= 1.0) ? parsed : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    @Transactional
    public void setModelThreshold(String modelId, double threshold) {
        if (!StringUtils.hasText(modelId)) {
            throw new IllegalArgumentException("模型 ID 不能为空");
        }
        if (!Double.isFinite(threshold) || threshold < 0.0 || threshold > 1.0) {
            throw new IllegalArgumentException("置信度阈值必须在 0~1 之间");
        }
        double rounded = Math.round(threshold * 100.0) / 100.0;
        upsert(MODEL_THRESHOLD_PREFIX + modelId, String.valueOf(rounded));
    }

    @Transactional(readOnly = true)
    public Map<String, String> getEditableSettings() {
        Map<String, String> result = new LinkedHashMap<>();
        EDITABLE_DEFAULTS.forEach((key, def) -> result.put(key, getValue(key, def)));
        return result;
    }

    @Transactional
    public Map<String, String> updateEditableSettings(Map<String, String> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return getEditableSettings();
        }
        for (Map.Entry<String, String> entry : incoming.entrySet()) {
            String key = entry.getKey();
            if (!EDITABLE_DEFAULTS.containsKey(key)) {
                throw new IllegalArgumentException("不支持修改配置项: " + key);
            }
            String value = entry.getValue() == null ? "" : entry.getValue().trim();
            validateEditable(key, value);
            upsert(key, value);
        }
        return getEditableSettings();
    }

    @Transactional
    public void upsert(String key, String value) {
        String normalized = value == null ? "" : value;
        Setting entity = settingRepository.findById(key).orElseGet(() -> new Setting(key, normalized));
        entity.setValue(normalized);
        settingRepository.save(entity);
        evictAfterCommit(Set.of(key));
    }

    private void validateEditable(String key, String value) {
        switch (key) {
            case SITE_TITLE -> {
                if (!StringUtils.hasText(value) || value.length() > 40) {
                    throw new IllegalArgumentException("站点名称长度需在 1~40 个字符之间");
                }
            }
            case HF_ENDPOINT -> {
                if (StringUtils.hasText(value)
                        && !value.startsWith("http://")
                        && !value.startsWith("https://")) {
                    throw new IllegalArgumentException("镜像地址必须以 http:// 或 https:// 开头");
                }
            }
            case HF_TOKEN -> {
                if (value.length() > 256 || value.contains(" ")) {
                    throw new IllegalArgumentException("Hugging Face Token 格式无效");
                }
            }
            default -> {
            }
        }
    }

    private void evictAfterCommit(Set<String> keys) {
        Runnable evict = () -> keys.forEach(settingsCache::invalidate);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evict.run();
                }
            });
        } else {
            evict.run();
        }
    }
}
