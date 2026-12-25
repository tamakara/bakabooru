package com.tamakara.bakabooru.module.model.service;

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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

@Slf4j
@Service
@RequiredArgsConstructor
public class ModelService {

    /** Known fixed vector dimensions for HNSW partial expression indexes. */
    private static final Map<String, Integer> MODEL_DIMENSIONS = Map.of(
            "siglip2-base-patch16-224", 768,
            "clip-vit-base-patch32", 512
    );

    private final InferenceClient client;
    private final SettingService settingService;
    private final ImageRepository imageRepository;

    public Integer dimensionOf(String modelId) {
        return modelId == null ? null : MODEL_DIMENSIONS.get(modelId);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUpActiveModelsOnStartup() {
        Thread.ofVirtual().start(() -> {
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

    @Transactional(readOnly = true)
    public List<ModelInfoDto> listModels() {
        List<RemoteModelInfo> remote = client.listModels();
        String activeEmb = settingService.getActiveEmbeddingId();
        String activeTagger = settingService.getActiveTaggerId();
        long totalImages = imageRepository.count();
        long taggedImages = totalImages > 0 ? imageRepository.countImagesWithAiTags() : 0L;

        return remote.stream()
                .map(item -> toDto(item, activeEmb, activeTagger, totalImages, taggedImages))
                .toList();
    }

    public ModelInfoDto download(String modelId) {
        String rawEndpoint = settingService.getHfEndpoint();
        String hfEndpoint = (rawEndpoint == null || rawEndpoint.isBlank())
                ? "https://huggingface.co"
                : rawEndpoint.trim();
        // Do not auto-load on download so active models are never unexpectedly evicted
        RemoteModelInfo remote = client.downloadModel(modelId, hfEndpoint, false);
        long totalImages = imageRepository.count();
        long taggedImages = totalImages > 0 ? imageRepository.countImagesWithAiTags() : 0L;
        return toDto(remote, settingService.getActiveEmbeddingId(), settingService.getActiveTaggerId(), totalImages, taggedImages);
    }

    /**
     * Immediately persists the active model choice and triggers non-blocking GPU loading in the background.
     */
    @Transactional
    public ModelInfoDto enable(String modelId) {
        RemoteModelInfo target = client.listModels().stream()
                .filter(m -> modelId.equals(m.id()))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException("模型不存在: " + modelId));
        if (!"READY".equalsIgnoreCase(target.state())) {
            throw new IllegalStateException("请先等待模型下载完成后再启用");
        }

        String key = "TAGGER".equalsIgnoreCase(target.type())
                ? SettingService.ACTIVE_TAGGER_ID
                : SettingService.ACTIVE_EMBEDDING_ID;
        settingService.upsert(key, target.id());

        // Non-blocking async load (<50ms)
        RemoteModelInfo updated = client.loadModel(modelId);
        long totalImages = imageRepository.count();
        long taggedImages = totalImages > 0 ? imageRepository.countImagesWithAiTags() : 0L;
        return toDto(updated != null ? updated : target,
                settingService.getActiveEmbeddingId(),
                settingService.getActiveTaggerId(),
                totalImages,
                taggedImages);
    }

    @Transactional
    public ModelInfoDto disable(String modelId) {
        if (modelId.equals(settingService.getActiveEmbeddingId())) {
            settingService.upsert(SettingService.ACTIVE_EMBEDDING_ID, "");
        }
        if (modelId.equals(settingService.getActiveTaggerId())) {
            settingService.upsert(SettingService.ACTIVE_TAGGER_ID, "");
        }
        RemoteModelInfo info = client.unloadModel(modelId);
        long totalImages = imageRepository.count();
        long taggedImages = totalImages > 0 ? imageRepository.countImagesWithAiTags() : 0L;
        return toDto(info, settingService.getActiveEmbeddingId(), settingService.getActiveTaggerId(), totalImages, taggedImages);
    }

    @Transactional
    public ModelInfoDto delete(String modelId) {
        if (modelId.equals(settingService.getActiveEmbeddingId())) {
            settingService.upsert(SettingService.ACTIVE_EMBEDDING_ID, "");
        }
        if (modelId.equals(settingService.getActiveTaggerId())) {
            settingService.upsert(SettingService.ACTIVE_TAGGER_ID, "");
        }
        RemoteModelInfo info = client.deleteModel(modelId);
        long totalImages = imageRepository.count();
        long taggedImages = totalImages > 0 ? imageRepository.countImagesWithAiTags() : 0L;
        return toDto(info, settingService.getActiveEmbeddingId(), settingService.getActiveTaggerId(), totalImages, taggedImages);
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
        long indexed = isTagger
                ? taggedImages
                : (totalImages > 0 ? imageRepository.countIndexedForModel(item.id()) : 0L);
        return new ModelInfoDto(
                item.id(),
                item.name(),
                item.type(),
                item.dimension(),
                item.description(),
                item.languages() == null ? List.of() : item.languages(),
                item.vramHint(),
                item.huggingFaceUrl(),
                item.state(),
                item.loaded(),
                item.loadState() != null ? item.loadState() : (item.loaded() ? "LOADED" : "UNLOADED"),
                item.loadError(),
                active,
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
