package com.tamakara.bakabooru.module.model.service;

import com.tamakara.bakabooru.module.image.repository.ImageRepository;
import com.tamakara.bakabooru.module.model.client.InferenceClient;
import com.tamakara.bakabooru.module.model.client.InferenceClient.RemoteModelInfo;
import com.tamakara.bakabooru.module.model.dto.ModelInfoDto;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    @Transactional(readOnly = true)
    public List<ModelInfoDto> listModels() {
        List<RemoteModelInfo> remote = client.listModels();
        String activeEmb = settingService.getActiveEmbeddingId();
        String activeTagger = settingService.getActiveTaggerId();
        long totalImages = imageRepository.count();

        return remote.stream()
                .map(item -> toDto(item, activeEmb, activeTagger, totalImages))
                .toList();
    }

    public ModelInfoDto download(String modelId) {
        String rawEndpoint = settingService.getHfEndpoint();
        String hfEndpoint = (rawEndpoint == null || rawEndpoint.isBlank())
                ? "https://huggingface.co"
                : rawEndpoint.trim();
        RemoteModelInfo remote = client.downloadModel(modelId, hfEndpoint, true);
        return toDto(remote, settingService.getActiveEmbeddingId(), settingService.getActiveTaggerId(), imageRepository.count());
    }

    @Transactional
    public ModelInfoDto enable(String modelId) {
        RemoteModelInfo loaded = client.loadModel(modelId);
        if (loaded == null) {
            throw new NoSuchElementException("模型不存在: " + modelId);
        }
        String key = "TAGGER".equalsIgnoreCase(loaded.type())
                ? SettingService.ACTIVE_TAGGER_ID
                : SettingService.ACTIVE_EMBEDDING_ID;
        settingService.upsert(key, loaded.id());
        return toDto(loaded, settingService.getActiveEmbeddingId(), settingService.getActiveTaggerId(), imageRepository.count());
    }

    @Transactional
    public ModelInfoDto disable(String modelId) {
        RemoteModelInfo info = client.unloadModel(modelId);
        if (modelId.equals(settingService.getActiveEmbeddingId())) {
            settingService.upsert(SettingService.ACTIVE_EMBEDDING_ID, "");
        }
        if (modelId.equals(settingService.getActiveTaggerId())) {
            settingService.upsert(SettingService.ACTIVE_TAGGER_ID, "");
        }
        return toDto(info, settingService.getActiveEmbeddingId(), settingService.getActiveTaggerId(), imageRepository.count());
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
        return toDto(info, settingService.getActiveEmbeddingId(), settingService.getActiveTaggerId(), imageRepository.count());
    }

    private ModelInfoDto toDto(RemoteModelInfo item, String activeEmb, String activeTagger, long totalImages) {
        boolean active = "TAGGER".equalsIgnoreCase(item.type())
                ? item.id().equals(activeTagger)
                : item.id().equals(activeEmb);
        long indexed = "EMBEDDING".equalsIgnoreCase(item.type())
                ? imageRepository.countIndexedForModel(item.id())
                : 0L;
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
