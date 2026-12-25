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
    public static final String TAG_THRESHOLD = "analysis.tag-threshold";
    public static final String ACTIVE_EMBEDDING_ID = "model.active-embedding-id";
    public static final String ACTIVE_TAGGER_ID = "model.active-tagger-id";
    public static final String HF_ENDPOINT = "model.hf-endpoint";

    public static final String AUTH_INITIALIZED = "auth.initialized";
    public static final String AUTH_PASSWORD_HASH = "auth.password-hash";
    public static final String AUTH_JWT_SECRET = "auth.jwt-secret";

    private static final Map<String, String> EDITABLE_DEFAULTS = Map.of(
            SITE_TITLE, "智能数字资产管理系统",
            TAG_THRESHOLD, "0.61",
            HF_ENDPOINT, ""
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

    public double getTagThreshold() {
        try {
            return Double.parseDouble(getValue(TAG_THRESHOLD, "0.61"));
        } catch (NumberFormatException ignored) {
            return 0.61;
        }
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
            case TAG_THRESHOLD -> {
                try {
                    double v = Double.parseDouble(value);
                    if (!Double.isFinite(v) || v < 0.0 || v > 1.0) {
                        throw new IllegalArgumentException("标签置信度阈值必须在 0~1 之间");
                    }
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException("标签置信度阈值必须是有效数字", ex);
                }
            }
            case HF_ENDPOINT -> {
                if (StringUtils.hasText(value)
                        && !value.startsWith("http://")
                        && !value.startsWith("https://")) {
                    throw new IllegalArgumentException("镜像地址必须以 http:// 或 https:// 开头");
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
