package com.tamakara.bakabooru.module.model.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tamakara.bakabooru.module.auth.service.AuthService;
import com.tamakara.bakabooru.module.model.client.InferenceClient;
import com.tamakara.bakabooru.module.model.client.InferenceClient.RemoteModelInfo;
import com.tamakara.bakabooru.module.model.dto.BootstrapStatusDto;
import com.tamakara.bakabooru.module.model.dto.BootstrapStatusDto.BootstrapModelItemDto;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
@RequiredArgsConstructor
public class ModelService {

    public static final String DEFAULT_EMBEDDING_ID = "siglip2-base-patch16-224";
    public static final String DEFAULT_TAGGER_ID = "cl-tagger-v2";

    /** Known fixed vector dimensions for HNSW partial expression indexes. */
    private static final Map<String, Integer> MODEL_DIMENSIONS = Map.of(
            DEFAULT_EMBEDDING_ID, 768
    );

    /** Recommended fixed confidence thresholds per tagger model. */
    private static final Map<String, Double> MODEL_DEFAULT_THRESHOLDS = Map.of(
            DEFAULT_TAGGER_ID, 0.55
    );

    private static final double FALLBACK_TAG_THRESHOLD = 0.55;
    private static final int MAX_CONNECT_RETRIES = 30;
    private static final long CONNECT_RETRY_MS = 2000L;
    private static final long DOWNLOAD_POLL_MS = 1000L;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final InferenceClient client;
    private final SettingService settingService;
    private final AuthService authService;

    private final AtomicBoolean bootstrapRunning = new AtomicBoolean(false);
    private final AtomicReference<String> phase = new AtomicReference<>("WAITING_SETUP");
    private final AtomicReference<String> bootstrapError = new AtomicReference<>(null);
    private final AtomicReference<String> loadingModelId = new AtomicReference<>(null);
    private final AtomicReference<List<RemoteModelInfo>> lastKnownRemoteModels = new AtomicReference<>(List.of());
    private final ConcurrentHashMap<String, String> modelErrors = new ConcurrentHashMap<>();

    public Integer dimensionOf(String modelId) {
        return modelId == null ? null : MODEL_DIMENSIONS.get(modelId);
    }

    public double defaultThresholdOf(String modelId) {
        if (!StringUtils.hasText(modelId)) {
            return FALLBACK_TAG_THRESHOLD;
        }
        Double preset = MODEL_DEFAULT_THRESHOLDS.get(modelId);
        if (preset != null) {
            return preset;
        }
        List<RemoteModelInfo> cached = lastKnownRemoteModels.get();
        if (cached != null) {
            for (RemoteModelInfo item : cached) {
                if (modelId.equals(item.id()) && item.defaultThreshold() != null) {
                    return item.defaultThreshold();
                }
            }
        }
        return FALLBACK_TAG_THRESHOLD;
    }

    public boolean isSystemReady() {
        return "READY".equals(phase.get());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (authService.isInitialized()) {
            triggerBootstrap();
        } else {
            phase.set("WAITING_SETUP");
        }
    }

    /**
     * Triggers the asynchronous startup pipeline (connect -> download missing models -> load into VRAM -> READY).
     * Safe to invoke multiple times; concurrent invocations coalesce cleanly.
     */
    public BootstrapStatusDto triggerBootstrap() {
        if (isSystemReady()) {
            return getBootstrapStatus();
        }
        if (bootstrapRunning.compareAndSet(false, true)) {
            bootstrapError.set(null);
            modelErrors.clear();
            loadingModelId.set(null);
            phase.set("CONNECTING");
            Thread.ofVirtual()
                    .name("model-bootstrap")
                    .start(this::runBootstrapPipeline);
        }
        return getBootstrapStatus();
    }

    public BootstrapStatusDto retryBootstrap(String optionalHfToken) {
        if (optionalHfToken != null) {
            String trimmed = optionalHfToken.trim();
            if (trimmed.length() > 256 || trimmed.contains(" ")) {
                throw new IllegalArgumentException("Hugging Face Token 格式无效");
            }
            if (StringUtils.hasText(trimmed)) {
                settingService.upsert(SettingService.HF_TOKEN, trimmed);
            }
        }
        if (isSystemReady()) {
            return getBootstrapStatus();
        }
        return triggerBootstrap();
    }

    public BootstrapStatusDto getBootstrapStatus() {
        String currentPhase = phase.get();
        boolean hasToken = StringUtils.hasText(settingService.getHfToken());

        // If initialized and not yet running/ready/failed, kick off bootstrap lazily (e.g. after setup or hot reload)
        if ("WAITING_SETUP".equals(currentPhase) && authService.isInitialized()) {
            triggerBootstrap();
            currentPhase = phase.get();
        }

        List<RemoteModelInfo> snapshot = lastKnownRemoteModels.get();
        String activeLoading = loadingModelId.get();
        List<BootstrapModelItemDto> items = snapshot.stream()
                .map(m -> toBootstrapItem(m, activeLoading))
                .toList();

        return new BootstrapStatusDto(
                currentPhase,
                "READY".equals(currentPhase),
                hasToken,
                bootstrapError.get(),
                items
        );
    }

    private void runBootstrapPipeline() {
        try {
            // 1. Wait for inference service to become reachable
            List<RemoteModelInfo> models = waitForInference();
            if (models == null) {
                failBootstrap("无法连接到推理服务，请检查 inference 容器是否正常运行");
                return;
            }
            if (models.isEmpty()) {
                failBootstrap("推理服务未注册任何可用模型");
                return;
            }
            lastKnownRemoteModels.set(models);

            // Fast path: everything already downloaded & loaded (e.g. inference stayed up across app restart)
            if (allDownloaded(models) && allLoaded(models)) {
                commitReady();
                return;
            }

            // 2. Download all missing models first (before ONNX session creation holds Python GIL)
            if (!allDownloaded(models)) {
                phase.set("DOWNLOADING");
                String hfToken = settingService.getHfToken();
                boolean triggerFailed = false;

                for (RemoteModelInfo m : models) {
                    if ("READY".equalsIgnoreCase(m.state()) || "DOWNLOADING".equalsIgnoreCase(m.state())) {
                        continue;
                    }
                    try {
                        RemoteModelInfo started = client.downloadModel(m.id(), hfToken, false);
                        updateCachedModel(started);
                    } catch (Exception ex) {
                        String msg = extractError(ex);
                        modelErrors.put(m.id(), msg);
                        triggerFailed = true;
                        log.warn("Failed to start download for {}: {}", m.id(), msg);
                    }
                }

                // Poll download progress until no model is downloading
                while (true) {
                    sleepQuietly(DOWNLOAD_POLL_MS);
                    try {
                        models = client.listModels();
                        lastKnownRemoteModels.set(models);
                    } catch (Exception ex) {
                        log.debug("Transient poll error during download: {}", ex.getMessage());
                        continue;
                    }
                    boolean anyDownloading = models.stream().anyMatch(m -> "DOWNLOADING".equalsIgnoreCase(m.state()));
                    if (!anyDownloading) {
                        break;
                    }
                }

                for (RemoteModelInfo m : models) {
                    if (!"READY".equalsIgnoreCase(m.state())) {
                        String msg = StringUtils.hasText(m.errorMessage())
                                ? m.errorMessage()
                                : modelErrors.getOrDefault(m.id(), "模型下载未完成");
                        modelErrors.put(m.id(), msg);
                        triggerFailed = true;
                    }
                }

                if (triggerFailed || !allDownloaded(models)) {
                    failBootstrap("部分模型下载失败，请检查网络或 Hugging Face Token 后重试");
                    return;
                }
            }

            // 3. Load all models sequentially into GPU/CPU VRAM (serving cached snapshot to /boot during GIL hold)
            phase.set("LOADING");
            for (RemoteModelInfo m : models) {
                if (m.loaded()) {
                    continue;
                }
                loadingModelId.set(m.id());
                try {
                    RemoteModelInfo loaded = client.loadModelBlocking(m.id());
                    if (loaded != null) {
                        updateCachedModel(loaded);
                    }
                } catch (Exception ex) {
                    String msg = extractError(ex);
                    modelErrors.put(m.id(), msg);
                    loadingModelId.set(null);
                    failBootstrap("模型 " + m.name() + " 加载失败：" + msg);
                    return;
                } finally {
                    loadingModelId.set(null);
                }
            }

            // Final confirmation snapshot
            try {
                lastKnownRemoteModels.set(client.listModels());
            } catch (Exception ignored) {
                // Keep updated cached snapshot
            }

            commitReady();
        } catch (Exception ex) {
            String msg = extractError(ex);
            log.error("Unexpected error during model bootstrap: {}", msg, ex);
            failBootstrap("模型初始化异常：" + msg);
        } finally {
            bootstrapRunning.set(false);
        }
    }

    private List<RemoteModelInfo> waitForInference() {
        for (int attempt = 1; attempt <= MAX_CONNECT_RETRIES; attempt++) {
            try {
                return client.listModels();
            } catch (Exception ex) {
                log.debug("Waiting for inference service (attempt {}/{}): {}", attempt, MAX_CONNECT_RETRIES, ex.getMessage());
                if (attempt < MAX_CONNECT_RETRIES) {
                    sleepQuietly(CONNECT_RETRY_MS);
                }
            }
        }
        return null;
    }

    private void commitReady() {
        settingService.upsert(SettingService.ACTIVE_EMBEDDING_ID, DEFAULT_EMBEDDING_ID);
        settingService.upsert(SettingService.ACTIVE_TAGGER_ID, DEFAULT_TAGGER_ID);
        bootstrapError.set(null);
        modelErrors.clear();
        phase.set("READY");
        log.info("All AI models downloaded and loaded; system is READY ({}, {})", DEFAULT_EMBEDDING_ID, DEFAULT_TAGGER_ID);
    }

    private void failBootstrap(String reason) {
        bootstrapError.set(reason);
        phase.set("FAILED");
        log.warn("System bootstrap failed: {}", reason);
    }

    private static boolean allDownloaded(List<RemoteModelInfo> models) {
        return !models.isEmpty() && models.stream().allMatch(m -> "READY".equalsIgnoreCase(m.state()));
    }

    private static boolean allLoaded(List<RemoteModelInfo> models) {
        return !models.isEmpty() && models.stream().allMatch(RemoteModelInfo::loaded);
    }

    private void updateCachedModel(RemoteModelInfo updated) {
        if (updated == null) {
            return;
        }
        lastKnownRemoteModels.updateAndGet(current -> current.stream()
                .map(item -> item.id().equals(updated.id()) ? updated : item)
                .toList());
    }

    private BootstrapModelItemDto toBootstrapItem(RemoteModelInfo item, String activeLoadingId) {
        boolean isLoadingNow = item.id().equals(activeLoadingId);
        String loadState = isLoadingNow
                ? "LOADING"
                : (item.loaded() ? "LOADED" : (item.loadState() != null ? item.loadState() : "UNLOADED"));

        String err = modelErrors.get(item.id());
        if (!StringUtils.hasText(err)) {
            err = StringUtils.hasText(item.loadError()) ? item.loadError() : item.errorMessage();
        }
        if (isLoadingNow || item.loaded()) {
            err = null;
        }

        String state = item.state();
        if (StringUtils.hasText(err) && !"READY".equalsIgnoreCase(state) && !"DOWNLOADING".equalsIgnoreCase(state)) {
            state = "FAILED";
        }
        if (StringUtils.hasText(err) && "READY".equalsIgnoreCase(state) && !item.loaded() && !isLoadingNow) {
            loadState = "FAILED";
        }

        return new BootstrapModelItemDto(
                item.id(),
                item.name(),
                item.type(),
                item.vramHint(),
                item.huggingFaceUrl(),
                item.requiresAuth(),
                state,
                loadState,
                item.loaded(),
                item.downloadProgress(),
                item.downloadedBytes(),
                item.totalBytes(),
                item.currentFile(),
                err
        );
    }

    private static String extractError(Exception ex) {
        if (ex instanceof RestClientResponseException respEx) {
            String body = respEx.getResponseBodyAsString();
            if (StringUtils.hasText(body)) {
                try {
                    JsonNode node = OBJECT_MAPPER.readTree(body);
                    if (node.hasNonNull("detail")) {
                        return node.get("detail").asText();
                    }
                } catch (Exception ignored) {
                    // fall back
                }
            }
            return "推理服务返回错误 (" + respEx.getStatusCode().value() + ")";
        }
        return StringUtils.hasText(ex.getMessage()) ? ex.getMessage() : "操作失败";
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
