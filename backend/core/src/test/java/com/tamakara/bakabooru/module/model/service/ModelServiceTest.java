package com.tamakara.bakabooru.module.model.service;

import com.tamakara.bakabooru.module.analysis.entity.AnalysisJobStatus;
import com.tamakara.bakabooru.module.analysis.repository.AnalysisJobRepository;
import com.tamakara.bakabooru.module.auth.service.AuthService;
import com.tamakara.bakabooru.module.image.repository.ImageRepository;
import com.tamakara.bakabooru.module.model.client.InferenceClient;
import com.tamakara.bakabooru.module.model.client.InferenceClient.RemoteModelInfo;
import com.tamakara.bakabooru.module.model.client.InferenceClient.RemoteRuntimeInfo;
import com.tamakara.bakabooru.module.model.dto.BootstrapStatusDto;
import com.tamakara.bakabooru.module.model.dto.ModelOverviewDto;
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
    @Mock
    private ImageRepository imageRepository;
    @Mock
    private AnalysisJobRepository analysisJobRepository;

    private ModelService modelService;
    private Map<String, String> settings;

    @BeforeEach
    void setUp() {
        settings = new ConcurrentHashMap<>();
        settings.put(SettingService.HF_TOKEN, "hf_test_token");

        lenient().when(authService.isInitialized()).thenReturn(true);
        lenient().when(settingService.getHfToken())
                .thenAnswer(inv -> settings.getOrDefault(SettingService.HF_TOKEN, ""));
        lenient().when(settingService.getActiveEmbeddingId())
                .thenAnswer(inv -> settings.getOrDefault(SettingService.ACTIVE_EMBEDDING_ID, ""));
        lenient().when(settingService.getActiveTaggerId())
                .thenAnswer(inv -> settings.getOrDefault(SettingService.ACTIVE_TAGGER_ID, ""));
        lenient().doAnswer(inv -> {
            settings.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(settingService).upsert(anyString(), anyString());
        lenient().when(imageRepository.count()).thenReturn(10L);
        lenient().when(imageRepository.countImagesWithAiTags()).thenReturn(8L);
        lenient().when(imageRepository.countIndexedForModel(anyString())).thenReturn(9L);
        lenient().when(analysisJobRepository.countGroupedByModelAndStatus(anyList())).thenReturn(List.of());

        modelService = new ModelService(client, settingService, authService, imageRepository, analysisJobRepository);
    }

    private RemoteModelInfo remoteModel(String id, String type, String state, boolean loaded, String loadState, String err) {
        boolean isEmb = "EMBEDDING".equals(type);
        return new RemoteModelInfo(
                id, id, type, isEmb ? 768 : null, isEmb ? null : 0.55, !isEmb, "desc",
                List.of("zh"), "1.5 GB", "https://hf.co/" + id,
                state, loaded, loadState, err, "READY".equals(state) ? 100.0 : 50.0, 50L, 100L, null, err,
                1_500_000_000L, loaded ? 1_200_000_000L : 0L, 0, 0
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
    void overviewAggregatesRuntimeResourcesAndQueueStats() {
        settings.put(SettingService.ACTIVE_EMBEDDING_ID, ModelService.DEFAULT_EMBEDDING_ID);
        settings.put(SettingService.ACTIVE_TAGGER_ID, ModelService.DEFAULT_TAGGER_ID);

        when(client.listModels()).thenReturn(List.of(
                remoteModel(ModelService.DEFAULT_EMBEDDING_ID, "EMBEDDING", "READY", true, "LOADED", null),
                remoteModel(ModelService.DEFAULT_TAGGER_ID, "TAGGER", "READY", true, "LOADED", null)
        ));
        when(client.getRuntimeInfo()).thenReturn(
                new RemoteRuntimeInfo("cuda", "RTX 5060 Laptop", 3_800_000_000L, 8_589_934_592L, 900_000_000L)
        );
        when(analysisJobRepository.countGroupedByModelAndStatus(anyList())).thenReturn(List.of(
                new Object[]{ModelService.DEFAULT_TAGGER_ID, AnalysisJobStatus.RUNNING, 1L},
                new Object[]{ModelService.DEFAULT_TAGGER_ID, AnalysisJobStatus.PENDING, 4L}
        ));

        ModelOverviewDto overview = modelService.getOverview();
        assertThat(overview.runtime().reachable()).isTrue();
        assertThat(overview.runtime().gpuName()).isEqualTo("RTX 5060 Laptop");
        assertThat(overview.runtime().totalDiskBytes()).isEqualTo(3_000_000_000L);
        assertThat(overview.models()).hasSize(2);

        var taggerCard = overview.models().get(1);
        assertThat(taggerCard.computing()).isTrue();
        assertThat(taggerCard.runningJobs()).isEqualTo(1L);
        assertThat(taggerCard.pendingJobs()).isEqualTo(4L);
        assertThat(taggerCard.indexedImageCount()).isEqualTo(8L);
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
