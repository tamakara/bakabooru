package com.tamakara.bakabooru.module.model.service;

import com.tamakara.bakabooru.module.image.repository.ImageRepository;
import com.tamakara.bakabooru.module.model.client.InferenceClient;
import com.tamakara.bakabooru.module.model.client.InferenceClient.RemoteModelInfo;
import com.tamakara.bakabooru.module.model.dto.ModelInfoDto;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ModelServiceTest {

    @Mock
    private InferenceClient client;
    @Mock
    private SettingService settingService;
    @Mock
    private ImageRepository imageRepository;

    private ModelService modelService;
    private Map<String, String> settings;

    @BeforeEach
    void setUp() {
        settings = new ConcurrentHashMap<>();
        settings.put(SettingService.ACTIVE_EMBEDDING_ID, "previous-embedding-model");
        settings.put(SettingService.ACTIVE_TAGGER_ID, "");

        lenient().when(settingService.getActiveEmbeddingId())
                .thenAnswer(inv -> settings.getOrDefault(SettingService.ACTIVE_EMBEDDING_ID, ""));
        lenient().when(settingService.getActiveTaggerId())
                .thenAnswer(inv -> settings.getOrDefault(SettingService.ACTIVE_TAGGER_ID, ""));
        lenient().doAnswer(inv -> {
            settings.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(settingService).upsert(anyString(), anyString());
        lenient().when(settingService.getModelThreshold(anyString(), org.mockito.ArgumentMatchers.anyDouble()))
                .thenAnswer(inv -> {
                    String raw = settings.get(SettingService.MODEL_THRESHOLD_PREFIX + inv.getArgument(0));
                    return raw != null ? Double.parseDouble(raw) : inv.getArgument(1);
                });
        lenient().doAnswer(inv -> {
            settings.put(SettingService.MODEL_THRESHOLD_PREFIX + inv.getArgument(0), String.valueOf((Object) inv.getArgument(1)));
            return null;
        }).when(settingService).setModelThreshold(anyString(), org.mockito.ArgumentMatchers.anyDouble());
        lenient().when(imageRepository.count()).thenReturn(0L);

        modelService = new ModelService(client, settingService, imageRepository);
    }

    private RemoteModelInfo remoteModel(String id, String type, boolean loaded, String loadState) {
        boolean isEmb = "EMBEDDING".equals(type);
        return new RemoteModelInfo(
                id, id, type, isEmb ? 768 : null, isEmb ? null : 0.55, !isEmb, "desc",
                List.of("zh"), "1GB", "https://hf.co/" + id,
                "READY", loaded, loadState, null, 100.0, 100L, 100L, null, null
        );
    }

    @Test
    void enableSwitchesOnlyAfterBlockingLoadSucceeds() throws Exception {
        CountDownLatch loadStarted = new CountDownLatch(1);
        CountDownLatch allowFinish = new CountDownLatch(1);

        RemoteModelInfo clip = remoteModel("previous-embedding-model", "EMBEDDING", true, "LOADED");
        RemoteModelInfo siglip = remoteModel("siglip2-base-patch16-224", "EMBEDDING", false, "UNLOADED");
        when(client.listModels()).thenReturn(List.of(clip, siglip));

        when(client.loadModelBlocking("siglip2-base-patch16-224")).thenAnswer(inv -> {
            loadStarted.countDown();
            allowFinish.await(5, TimeUnit.SECONDS);
            return remoteModel("siglip2-base-patch16-224", "EMBEDDING", true, "LOADED");
        });

        ModelInfoDto dto = modelService.enable("siglip2-base-patch16-224");
        assertThat(dto.activating()).isTrue();
        assertThat(dto.active()).isFalse();
        assertThat(dto.loadState()).isEqualTo("LOADING");
        // Previously active model remains active until the new model actually starts
        assertThat(settings.get(SettingService.ACTIVE_EMBEDDING_ID)).isEqualTo("previous-embedding-model");

        assertThat(loadStarted.await(5, TimeUnit.SECONDS)).isTrue();

        // A second concurrent same-type enable is rejected while activating
        assertThatThrownBy(() -> modelService.enable("previous-embedding-model"))
                .isInstanceOf(IllegalStateException.class);

        // Allow load to finish
        allowFinish.countDown();

        long deadline = System.currentTimeMillis() + 5000;
        while (!"siglip2-base-patch16-224".equals(settings.get(SettingService.ACTIVE_EMBEDDING_ID))
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertThat(settings.get(SettingService.ACTIVE_EMBEDDING_ID)).isEqualTo("siglip2-base-patch16-224");
    }

    @Test
    void failedActivationKeepsPreviousActiveModelUnchanged() throws Exception {
        CountDownLatch attempted = new CountDownLatch(1);
        RemoteModelInfo clip = remoteModel("previous-embedding-model", "EMBEDDING", true, "LOADED");
        RemoteModelInfo siglip = remoteModel("siglip2-base-patch16-224", "EMBEDDING", false, "UNLOADED");
        when(client.listModels()).thenReturn(List.of(clip, siglip));

        when(client.loadModelBlocking("siglip2-base-patch16-224")).thenAnswer(inv -> {
            attempted.countDown();
            throw new RuntimeException("CUDA OOM");
        });

        ModelInfoDto dto = modelService.enable("siglip2-base-patch16-224");
        assertThat(dto.activating()).isTrue();
        assertThat(attempted.await(5, TimeUnit.SECONDS)).isTrue();

        long deadline = System.currentTimeMillis() + 5000;
        ModelInfoDto latest = null;
        while (System.currentTimeMillis() < deadline) {
            latest = modelService.listModels().stream()
                    .filter(m -> m.id().equals("siglip2-base-patch16-224"))
                    .findFirst()
                    .orElseThrow();
            if (!latest.activating()) {
                break;
            }
            Thread.sleep(20);
        }
        assertThat(latest).isNotNull();
        assertThat(latest.activating()).isFalse();
        assertThat(latest.active()).isFalse();
        assertThat(latest.loadState()).isEqualTo("FAILED");
        assertThat(latest.loadError()).contains("CUDA OOM");
        assertThat(settings.get(SettingService.ACTIVE_EMBEDDING_ID)).isEqualTo("previous-embedding-model");
    }

    @Test
    void embeddingAndTaggerCanActivateConcurrently() throws Exception {
        CountDownLatch bothStarted = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);

        RemoteModelInfo siglip = remoteModel("siglip2-base-patch16-224", "EMBEDDING", false, "UNLOADED");
        RemoteModelInfo tagger = remoteModel("cl-tagger-v2", "TAGGER", false, "UNLOADED");
        when(client.listModels()).thenReturn(List.of(siglip, tagger));

        when(client.loadModelBlocking(anyString())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            bothStarted.countDown();
            release.await(5, TimeUnit.SECONDS);
            return remoteModel(id, id.contains("tagger") ? "TAGGER" : "EMBEDDING", true, "LOADED");
        });

        ModelInfoDto embDto = modelService.enable("siglip2-base-patch16-224");
        ModelInfoDto tagDto = modelService.enable("cl-tagger-v2");

        assertThat(embDto.activating()).isTrue();
        assertThat(tagDto.activating()).isTrue();
        assertThat(bothStarted.await(5, TimeUnit.SECONDS)).isTrue();

        release.countDown();

        long deadline = System.currentTimeMillis() + 5000;
        while ((!"siglip2-base-patch16-224".equals(settings.get(SettingService.ACTIVE_EMBEDDING_ID))
                || !"cl-tagger-v2".equals(settings.get(SettingService.ACTIVE_TAGGER_ID)))
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertThat(settings.get(SettingService.ACTIVE_EMBEDDING_ID)).isEqualTo("siglip2-base-patch16-224");
        assertThat(settings.get(SettingService.ACTIVE_TAGGER_ID)).isEqualTo("cl-tagger-v2");
    }

    @Test
    void updateThresholdAppliesPerTaggerModel() {
        RemoteModelInfo tagger = remoteModel("cl-tagger-v2", "TAGGER", true, "LOADED");
        when(client.listModels()).thenReturn(List.of(tagger));

        ModelInfoDto updated = modelService.updateThreshold("cl-tagger-v2", 0.65);
        assertThat(updated.threshold()).isEqualTo(0.65);
        assertThat(updated.defaultThreshold()).isEqualTo(0.55);
        assertThat(updated.requiresAuth()).isTrue();
    }

    @Test
    void listModelsServesCachedSnapshotWhileActivatingWithoutCallingInference() throws Exception {
        CountDownLatch loadStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        RemoteModelInfo siglip = remoteModel("siglip2-base-patch16-224", "EMBEDDING", false, "UNLOADED");
        when(client.listModels()).thenReturn(List.of(siglip));
        when(client.loadModelBlocking("siglip2-base-patch16-224")).thenAnswer(inv -> {
            loadStarted.countDown();
            release.await(5, TimeUnit.SECONDS);
            return remoteModel("siglip2-base-patch16-224", "EMBEDDING", true, "LOADED");
        });

        modelService.enable("siglip2-base-patch16-224");
        assertThat(loadStarted.await(5, TimeUnit.SECONDS)).isTrue();

        // While activating, listModels serves cached snapshot immediately without blocking on inference
        List<ModelInfoDto> duringLoad = modelService.listModels();
        assertThat(duringLoad).hasSize(1);
        assertThat(duringLoad.get(0).activating()).isTrue();
        assertThat(duringLoad.get(0).loadState()).isEqualTo("LOADING");
        verify(client, times(1)).listModels();

        release.countDown();
    }
}
