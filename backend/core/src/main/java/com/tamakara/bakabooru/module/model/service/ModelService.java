package com.tamakara.bakabooru.module.model.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tamakara.bakabooru.module.image.repository.ImageRepository;
import com.tamakara.bakabooru.module.model.client.InferenceClient;
import com.tamakara.bakabooru.module.model.client.InferenceClient.RemoteModelInfo;
import com.tamakara.bakabooru.module.model.dto.ModelInfoDto;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
@RequiredArgsConstructor
public class ModelService {

    /** Known fixed vector dimensions for HNSW partial expression indexes. */
    private static final Map<String, Integer> MODEL_DIMENSIONS = Map.of(
            "siglip2-base-patch16-224", 768
    );

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private record PendingActivation(String modelId, long seq) {
    }

    private final InferenceClient client;
    private final SettingService settingService;
    private final ImageRepository imageRepository;

    /** Tracks one in-flight activation per model type (EMBEDDING / TAGGER) so status survives page refresh. */
    private final ConcurrentHashMap<String, PendingActivation> activatingByType = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> activationErrors = new ConcurrentHashMap<>();
    private final AtomicLong activationSeq = new AtomicLong(0);
    /** Snapshot of last known remote model list so polling never falsely shows disconnected while ONNX holds Python GIL. */
    private final AtomicReference<List<RemoteModelInfo>> lastKnownRemoteModels = new AtomicReference<>();

    private static final double FALLBACK_TAG_THRESHOLD = 0.55;

    public Integer dimensionOf(String modelId) {
        return modelId == null ? null : MODEL_DIMENSIONS.get(modelId);
    }

    public double defaultThresholdOf(String modelId) {
        if (!StringUtils.hasText(modelId)) {
            return FALLBACK_TAG_THRESHOLD;
        }
        List<RemoteModelInfo> cached = lastKnownRemoteModels.get();
        if (cached != null) {
            for (RemoteModelInfo item : cached) {
                if (modelId.equals(item.id()) && item.defaultThreshold() != null) {
                    return item.defaultThreshold();
                }
            }
        }
        try {
            return fetchRemoteModelsResilient().stream()
                    .filter(item -> modelId.equals(item.id()) && item.defaultThreshold() != null)
                    .map(RemoteModelInfo::defaultThreshold)
                    .findFirst()
                    .orElse(FALLBACK_TAG_THRESHOLD);
        } catch (Exception ignored) {
            return FALLBACK_TAG_THRESHOLD;
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUpActiveModelsOnStartup() {
        Thread.ofVirtual().name("model-warmup").start(() -> {
            triggerWarmLoad(settingService.getActiveEmbeddingId());
            triggerWarmLoad(settingService.getActiveTaggerId());
        });
    }

    private void triggerWarmLoad(String modelId) {
        if (!StringUtils.hasText(modelId)) {
            return;
        }
        try {
            client.loadModel(modelId);
            log.info("Triggered background warm-load for active model: {}", modelId);
        } catch (Exception ex) {
            log.debug("Skipped startup warm-load for {}: {}", modelId, ex.getMessage());
        }
    }

    public List<ModelInfoDto> listModels() {
        List<RemoteModelInfo> remote = fetchRemoteModelsResilient();
        String activeEmb = settingService.getActiveEmbeddingId();
        String activeTagger = settingService.getActiveTaggerId();
        long totalImages = imageRepository.count();
        long taggedImages = totalImages > 0 ? imageRepository.countImagesWithAiTags() : 0L;

        return remote.stream()
                .map(item -> toDto(item, activeEmb, activeTagger, totalImages, taggedImages))
                .toList();
    }

    private List<RemoteModelInfo> fetchRemoteModelsResilient() {
        List<RemoteModelInfo> cached = lastKnownRemoteModels.get();
        boolean hasActivating = !activatingByType.isEmpty();
        boolean hasDownloading = cached != null && cached.stream().anyMatch(m -> "DOWNLOADING".equalsIgnoreCase(m.state()));

        // While ONNX Runtime constructs a large CUDA session (e.g. SigLIP 2), Python's GIL can stall HTTP
        // polling for several seconds. Serve the up-to-date snapshot instantly so UI stays responsive.
        if (hasActivating && !hasDownloading && cached != null) {
            return cached;
        }

        try {
            List<RemoteModelInfo> fresh = client.listModels();
            lastKnownRemoteModels.set(fresh);
            return fresh;
        } catch (RestClientException ex) {
            if (hasActivating && cached != null) {
                log.debug("Inference busy activating model, serving cached model snapshot: {}", ex.getMessage());
                return cached;
            }
            throw ex;
        }
    }

    public ModelInfoDto download(String modelId) {
        String rawEndpoint = settingService.getHfEndpoint();
        String hfEndpoint = (rawEndpoint == null || rawEndpoint.isBlank())
                ? "https://huggingface.co"
                : rawEndpoint.trim();
        String hfToken = settingService.getHfToken();
        // Do not auto-load on download so active models are never unexpectedly evicted
        RemoteModelInfo remote = client.downloadModel(modelId, hfEndpoint, hfToken, false);
        updateCachedModel(remote, false);
        return buildDto(remote);
    }

    public ModelInfoDto updateThreshold(String modelId, double threshold) {
        RemoteModelInfo target = fetchRemoteModelsResilient().stream()
                .filter(m -> modelId.equals(m.id()))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException("模型不存在: " + modelId));
        if (!"TAGGER".equalsIgnoreCase(target.type())) {
            throw new IllegalArgumentException("仅标签模型支持配置置信度阈值");
        }
        settingService.setModelThreshold(modelId, threshold);
        return buildDto(target);
    }

    /**
     * Starts model activation asynchronously and only commits the active model switch
     * after the inference service confirms the model loaded cleanly.
     */
    public ModelInfoDto enable(String modelId) {
        List<RemoteModelInfo> remoteList = fetchRemoteModelsResilient();
        RemoteModelInfo target = remoteList.stream()
                .filter(m -> modelId.equals(m.id()))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException("模型不存在: " + modelId));
        if (!"READY".equalsIgnoreCase(target.state())) {
            throw new IllegalStateException("请先等待模型下载完成后再启用");
        }

        String normalizedType = normalizeType(target.type());
        String settingKey = "TAGGER".equals(normalizedType)
                ? SettingService.ACTIVE_TAGGER_ID
                : SettingService.ACTIVE_EMBEDDING_ID;

        PendingActivation existing = activatingByType.get(normalizedType);
        if (existing != null) {
            if (existing.modelId().equals(target.id())) {
                return buildDto(target);
            }
            throw new IllegalStateException("同类模型正在启动中，请等待当前启动完成");
        }

        activationErrors.remove(target.id());

        // Fast path: already resident in inference service memory/VRAM -> switch immediately
        if (target.loaded()) {
            settingService.upsert(settingKey, target.id());
            return buildDto(target);
        }

        PendingActivation pending = new PendingActivation(target.id(), activationSeq.incrementAndGet());
        PendingActivation race = activatingByType.putIfAbsent(normalizedType, pending);
        if (race != null) {
            if (race.modelId().equals(target.id())) {
                return buildDto(target);
            }
            throw new IllegalStateException("同类模型正在启动中，请等待当前启动完成");
        }

        Thread.ofVirtual()
                .name("model-activate-" + target.id())
                .start(() -> executeActivation(target.id(), normalizedType, settingKey, pending));

        return buildDto(target);
    }

    private void executeActivation(String modelId, String normalizedType, String settingKey, PendingActivation pending) {
        try {
            RemoteModelInfo loadedInfo = client.loadModelBlocking(modelId);
            if (loadedInfo != null) {
                updateCachedModel(loadedInfo, true);
            }
            if (pending.equals(activatingByType.get(normalizedType))) {
                settingService.upsert(settingKey, modelId);
                activationErrors.remove(modelId);
                log.info("Model {} loaded and switched as active {}", modelId, normalizedType);
            } else {
                log.info("Model {} finished loading but activation was superseded/cancelled", modelId);
            }
        } catch (Exception ex) {
            String errMsg = extractActivationError(ex);
            activationErrors.put(modelId, errMsg);
            log.warn("Model {} activation failed (active model unchanged): {}", modelId, errMsg);
        } finally {
            activatingByType.remove(normalizedType, pending);
        }
    }

    public ModelInfoDto disable(String modelId) {
        cancelPendingActivation(modelId);
        activationErrors.remove(modelId);

        if (modelId.equals(settingService.getActiveEmbeddingId())) {
            settingService.upsert(SettingService.ACTIVE_EMBEDDING_ID, "");
        }
        if (modelId.equals(settingService.getActiveTaggerId())) {
            settingService.upsert(SettingService.ACTIVE_TAGGER_ID, "");
        }
        RemoteModelInfo info = client.unloadModel(modelId);
        updateCachedModel(info, false);
        return buildDto(info);
    }

    public ModelInfoDto delete(String modelId) {
        if (isActivatingAnyType(modelId)) {
            throw new IllegalStateException("模型正在启动中，请等待启动完成后再删除");
        }
        activationErrors.remove(modelId);

        if (modelId.equals(settingService.getActiveEmbeddingId())) {
            settingService.upsert(SettingService.ACTIVE_EMBEDDING_ID, "");
        }
        if (modelId.equals(settingService.getActiveTaggerId())) {
            settingService.upsert(SettingService.ACTIVE_TAGGER_ID, "");
        }
        RemoteModelInfo info = client.deleteModel(modelId);
        updateCachedModel(info, false);
        return buildDto(info);
    }

    private void updateCachedModel(RemoteModelInfo updated, boolean unloadOtherSameType) {
        if (updated == null) {
            return;
        }
        lastKnownRemoteModels.updateAndGet(current -> {
            if (current == null) {
                return null;
            }
            return current.stream()
                    .map(item -> {
                        if (item.id().equals(updated.id())) {
                            return updated;
                        }
                        if (unloadOtherSameType && normalizeType(item.type()).equals(normalizeType(updated.type())) && item.loaded()) {
                            return new RemoteModelInfo(
                                    item.id(), item.name(), item.type(), item.dimension(),
                                    item.defaultThreshold(), item.requiresAuth(),
                                    item.description(), item.languages(), item.vramHint(),
                                    item.huggingFaceUrl(), item.state(),
                                    false, "UNLOADED", item.loadError(), item.downloadProgress(),
                                    item.downloadedBytes(), item.totalBytes(), item.currentFile(), item.errorMessage()
                            );
                        }
                        return item;
                    })
                    .toList();
        });
    }

    private void cancelPendingActivation(String modelId) {
        activatingByType.forEach((type, pending) -> {
            if (pending.modelId().equals(modelId)) {
                activatingByType.remove(type, pending);
            }
        });
    }

    private boolean isActivating(String modelId, String modelType) {
        PendingActivation pending = activatingByType.get(normalizeType(modelType));
        return pending != null && pending.modelId().equals(modelId);
    }

    private boolean isActivatingAnyType(String modelId) {
        return activatingByType.values().stream().anyMatch(p -> p.modelId().equals(modelId));
    }

    private static String normalizeType(String type) {
        return "TAGGER".equalsIgnoreCase(type) ? "TAGGER" : "EMBEDDING";
    }

    private static String extractActivationError(Exception ex) {
        if (ex instanceof RestClientResponseException respEx) {
            String body = respEx.getResponseBodyAsString();
            if (StringUtils.hasText(body)) {
                try {
                    JsonNode node = OBJECT_MAPPER.readTree(body);
                    if (node.hasNonNull("detail")) {
                        return node.get("detail").asText();
                    }
                } catch (Exception ignored) {
                    // fall back to raw message
                }
            }
            return "推理服务返回错误 (" + respEx.getStatusCode().value() + ")";
        }
        return StringUtils.hasText(ex.getMessage()) ? ex.getMessage() : "模型启动失败";
    }

    private ModelInfoDto buildDto(RemoteModelInfo item) {
        long totalImages = imageRepository.count();
        long taggedImages = totalImages > 0 ? imageRepository.countImagesWithAiTags() : 0L;
        return toDto(item, settingService.getActiveEmbeddingId(), settingService.getActiveTaggerId(), totalImages, taggedImages);
    }

    private ModelInfoDto toDto(
            RemoteModelInfo item,
            String activeEmb,
            String activeTagger,
            long totalImages,
            long taggedImages
    ) {
        boolean isTagger = "TAGGER".equalsIgnoreCase(item.type());
        boolean active = isTagger ? item.id().equals(activeTagger) : item.id().equals(activeEmb);
        boolean activating = isActivating(item.id(), item.type());

        if (item.loaded()) {
            activationErrors.remove(item.id());
        }

        String loadState;
        if (activating) {
            loadState = "LOADING";
        } else if (item.loadState() != null) {
            loadState = item.loadState();
        } else {
            loadState = item.loaded() ? "LOADED" : "UNLOADED";
        }

        String loadError = null;
        if (!activating) {
            if (StringUtils.hasText(item.loadError())) {
                loadError = item.loadError();
            } else if (activationErrors.containsKey(item.id())) {
                loadError = activationErrors.get(item.id());
                if ("UNLOADED".equals(loadState)) {
                    loadState = "FAILED";
                }
            }
        }

        long indexed = isTagger
                ? taggedImages
                : (totalImages > 0 ? imageRepository.countIndexedForModel(item.id()) : 0L);

        Double defaultThreshold = isTagger
                ? (item.defaultThreshold() != null ? item.defaultThreshold() : FALLBACK_TAG_THRESHOLD)
                : null;
        Double threshold = isTagger
                ? settingService.getModelThreshold(item.id(), defaultThreshold)
                : null;

        return new ModelInfoDto(
                item.id(),
                item.name(),
                item.type(),
                item.dimension(),
                threshold,
                defaultThreshold,
                item.requiresAuth(),
                item.description(),
                item.languages() == null ? List.of() : item.languages(),
                item.vramHint(),
                item.huggingFaceUrl(),
                item.state(),
                item.loaded(),
                loadState,
                loadError,
                active,
                activating,
                item.downloadProgress(),
                item.downloadedBytes(),
                item.totalBytes(),
                item.currentFile(),
                item.errorMessage(),
                indexed,
                totalImages
        );
    }
}
