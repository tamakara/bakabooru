package com.tamakara.bakabooru.module.model.service;

import com.tamakara.bakabooru.module.auth.service.AuthService;
import com.tamakara.bakabooru.module.model.client.InferenceClient;
import com.tamakara.bakabooru.module.model.client.InferenceClient.RemoteModelInfo;
import com.tamakara.bakabooru.module.model.dto.BootstrapStatusDto;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ModelServiceTest {

    @Mock
    private InferenceClient client;
    @Mock
    private SettingService settingService;
    @Mock
    private AuthService authService;

    private ModelService modelService;
    private Map<String, String> settings;

    @BeforeEach
    void setUp() {
        settings = new ConcurrentHashMap<>();
        settings.put(SettingService.HF_TOKEN, "hf_test_token");

        lenient().when(authService.isInitialized()).thenReturn(true);
        lenient().when(settingService.getHfToken())
                .thenAnswer(inv -> settings.getOrDefault(SettingService.HF_TOKEN, ""));
        lenient().doAnswer(inv -> {
            settings.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(settingService).upsert(anyString(), anyString());

        modelService = new ModelService(client, settingService, authService);
    }

    private RemoteModelInfo remoteModel(String id, String type, String state, boolean loaded, String loadState, String err) {
        boolean isEmb = "EMBEDDING".equals(type);
        return new RemoteModelInfo(
                id, id, type, isEmb ? 768 : null, isEmb ? null : 0.55, !isEmb, "desc",
                List.of("zh"), "1GB", "https://hf.co/" + id,
                state, loaded, loadState, err, "READY".equals(state) ? 100.0 : 50.0, 50L, 100L, null, err
        );
    }

    @Test
    void bootstrapDownloadsThenLoadsAllModelsAndCommitsReady() throws Exception {
        AtomicInteger pollCount = new AtomicInteger(0);
        when(client.listModels()).thenAnswer(inv -> {
            int n = pollCount.incrementAndGet();
            if (n == 1) {
                return List.of(
                        remoteModel(ModelService.DEFAULT_EMBEDDING_ID, "EMBEDDING", "NOT_INSTALLED", false, "UNLOADED", null),
                        remoteModel(ModelService.DEFAULT_TAGGER_ID, "TAGGER", "READY", false, "UNLOADED", null)
                );
            }
            return List.of(
                    remoteModel(ModelService.DEFAULT_EMBEDDING_ID, "EMBEDDING", "READY", false, "UNLOADED", null),
                    remoteModel(ModelService.DEFAULT_TAGGER_ID, "TAGGER", "READY", false, "UNLOADED", null)
            );
        });

        when(client.downloadModel(eq(ModelService.DEFAULT_EMBEDDING_ID), eq("hf_test_token"), eq(false)))
                .thenReturn(remoteModel(ModelService.DEFAULT_EMBEDDING_ID, "EMBEDDING", "DOWNLOADING", false, "UNLOADED", null));

        when(client.loadModelBlocking(anyString())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            String type = id.contains("tagger") ? "TAGGER" : "EMBEDDING";
            return remoteModel(id, type, "READY", true, "LOADED", null);
        });

        modelService.triggerBootstrap();

        long deadline = System.currentTimeMillis() + 5000;
        while (!modelService.isSystemReady() && System.currentTimeMillis() < deadline) {
            Thread.sleep(30);
        }

        BootstrapStatusDto status = modelService.getBootstrapStatus();
        assertThat(status.ready()).isTrue();
        assertThat(status.phase()).isEqualTo("READY");
        assertThat(settings.get(SettingService.ACTIVE_EMBEDDING_ID)).isEqualTo(ModelService.DEFAULT_EMBEDDING_ID);
        assertThat(settings.get(SettingService.ACTIVE_TAGGER_ID)).isEqualTo(ModelService.DEFAULT_TAGGER_ID);
    }

    @Test
    void bootstrapMarksFailedWhenDownloadFailsAndRecoversOnRetryWithToken() throws Exception {
        settings.put(SettingService.HF_TOKEN, "");

        when(client.listModels()).thenReturn(List.of(
                remoteModel(ModelService.DEFAULT_EMBEDDING_ID, "EMBEDDING", "READY", false, "UNLOADED", null),
                remoteModel(ModelService.DEFAULT_TAGGER_ID, "TAGGER", "NOT_INSTALLED", false, "UNLOADED", null)
        ));
        when(client.downloadModel(eq(ModelService.DEFAULT_TAGGER_ID), eq(""), eq(false)))
                .thenThrow(new IllegalStateException("请配置 HF Token"));

        modelService.triggerBootstrap();

        long deadline = System.currentTimeMillis() + 5000;
        while (!"FAILED".equals(modelService.getBootstrapStatus().phase()) && System.currentTimeMillis() < deadline) {
            Thread.sleep(30);
        }

        BootstrapStatusDto failed = modelService.getBootstrapStatus();
        assertThat(failed.ready()).isFalse();
        assertThat(failed.phase()).isEqualTo("FAILED");
        assertThat(failed.hasHfToken()).isFalse();

        // Retry with valid token succeeds
        when(client.listModels()).thenReturn(List.of(
                remoteModel(ModelService.DEFAULT_EMBEDDING_ID, "EMBEDDING", "READY", true, "LOADED", null),
                remoteModel(ModelService.DEFAULT_TAGGER_ID, "TAGGER", "READY", true, "LOADED", null)
        ));
        modelService.retryBootstrap("hf_valid_token");

        deadline = System.currentTimeMillis() + 5000;
        while (!modelService.isSystemReady() && System.currentTimeMillis() < deadline) {
            Thread.sleep(30);
        }
        assertThat(modelService.isSystemReady()).isTrue();
        assertThat(settings.get(SettingService.HF_TOKEN)).isEqualTo("hf_valid_token");
    }

    @Test
    void bootstrapStatusServesSnapshotImmediatelyWhileLoading() throws Exception {
        CountDownLatch loadingStarted = new CountDownLatch(1);
        CountDownLatch releaseLoad = new CountDownLatch(1);

        when(client.listModels()).thenReturn(List.of(
                remoteModel(ModelService.DEFAULT_EMBEDDING_ID, "EMBEDDING", "READY", false, "UNLOADED", null),
                remoteModel(ModelService.DEFAULT_TAGGER_ID, "TAGGER", "READY", true, "LOADED", null)
        ));
        when(client.loadModelBlocking(ModelService.DEFAULT_EMBEDDING_ID)).thenAnswer(inv -> {
            loadingStarted.countDown();
            releaseLoad.await(5, TimeUnit.SECONDS);
            return remoteModel(ModelService.DEFAULT_EMBEDDING_ID, "EMBEDDING", "READY", true, "LOADED", null);
        });

        modelService.triggerBootstrap();
        assertThat(loadingStarted.await(5, TimeUnit.SECONDS)).isTrue();

        BootstrapStatusDto duringLoad = modelService.getBootstrapStatus();
        assertThat(duringLoad.phase()).isEqualTo("LOADING");
        assertThat(duringLoad.ready()).isFalse();
        assertThat(duringLoad.models().get(0).loadState()).isEqualTo("LOADING");

        releaseLoad.countDown();
    }
}
