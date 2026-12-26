package com.tamakara.bakabooru.module.model.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tamakara.bakabooru.module.analysis.entity.AnalysisJobStatus;
import com.tamakara.bakabooru.module.analysis.repository.AnalysisJobRepository;
import com.tamakara.bakabooru.module.auth.service.AuthService;
import com.tamakara.bakabooru.module.image.repository.ImageRepository;
import com.tamakara.bakabooru.module.model.client.InferenceClient;
import com.tamakara.bakabooru.module.model.client.InferenceClient.RemoteModelInfo;
import com.tamakara.bakabooru.module.model.client.InferenceClient.RemoteRuntimeInfo;
import com.tamakara.bakabooru.module.model.dto.BootstrapStatusDto;
import com.tamakara.bakabooru.module.model.dto.BootstrapStatusDto.BootstrapModelItemDto;
import com.tamakara.bakabooru.module.model.dto.ModelOverviewDto;
import com.tamakara.bakabooru.module.model.dto.ModelOverviewDto.ModelCardDto;
import com.tamakara.bakabooru.module.model.dto.ModelOverviewDto.RuntimeOverviewDto;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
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

    private record PendingActivation(String modelId, long seq) {
    }

    private record JobCounts(long pending, long running, long failed) {
        static final JobCounts ZERO = new JobCounts(0, 0, 0);
    }

    private final InferenceClient client;
    private final SettingService settingService;
    private final AuthService authService;
    private final ImageRepository imageRepository;
    private final AnalysisJobRepository analysisJobRepository;

    // Startup bootstrap state
    private final AtomicBoolean bootstrapRunning = new AtomicBoolean(false);
    private final AtomicReference<String> phase = new AtomicReference<>("WAITING_SETUP");
    private final AtomicReference<String> bootstrapError = new AtomicReference<>(null);
    private final AtomicReference<String> loadingModelId = new AtomicReference<>(null);
    private final AtomicReference<List<RemoteModelInfo>> lastKnownRemoteModels = new AtomicReference<>(List.of());
    private final AtomicReference<RemoteRuntimeInfo> lastKnownRuntime = new AtomicReference<>(null);
    private final ConcurrentHashMap<String, String> modelErrors = new ConcurrentHashMap<>();

    // Per-type manual activation state (for /models management page)
    private final ConcurrentHashMap<String, PendingActivation> activatingByType = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> activationErrors = new ConcurrentHashMap<>();
    private final AtomicLong activationSeq = new AtomicLong(0);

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

    // ==================== Startup Bootstrap Pipeline ====================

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

    // ==================== Model Management Overview & Controls (/models) ====================

    public ModelOverviewDto getOverview() {
        boolean reachable = true;
        List<RemoteModelInfo> remote;
        RemoteRuntimeInfo runtimeInfo;

        try {
            remote = fetchRemoteModelsResilient();
            runtimeInfo = fetchRuntimeInfoResilient();
        } catch (RestClientException ex) {
            reachable = false;
            remote = lastKnownRemoteModels.get();
            runtimeInfo = lastKnownRuntime.get();
        }

        String activeEmb = settingService.getActiveEmbeddingId();
        String activeTagger = settingService.getActiveTaggerId();
        long totalImages = imageRepository.count();
        long taggedImages = totalImages > 0 ? imageRepository.countImagesWithAiTags() : 0L;
        Map<String, JobCounts> jobsByModel = loadJobCountsByModel();

        List<ModelCardDto> cards = remote.stream()
                .map(item -> toCardDto(item, activeEmb, activeTagger, totalImages, taggedImages,
                        jobsByModel.getOrDefault(item.id(), JobCounts.ZERO)))
                .toList();

        long totalDiskBytes = remote.stream().mapToLong(RemoteModelInfo::diskBytes).sum();
        RuntimeOverviewDto runtimeDto = new RuntimeOverviewDto(
                runtimeInfo != null && StringUtils.hasText(runtimeInfo.device()) ? runtimeInfo.device() : "unknown",
                runtimeInfo != null ? runtimeInfo.gpuName() : null,
                runtimeInfo != null ? runtimeInfo.vramUsedBytes() : 0L,
                runtimeInfo != null ? runtimeInfo.vramTotalBytes() : 0L,
                runtimeInfo != null ? runtimeInfo.processRssBytes() : 0L,
                totalDiskBytes,
                reachable
        );
        return new ModelOverviewDto(runtimeDto, cards);
    }

    public ModelCardDto download(String modelId) {
        String hfToken = settingService.getHfToken();
        RemoteModelInfo remote = client.downloadModel(modelId, hfToken, false);
        updateCachedModel(remote, false);
        return buildSingleCard(remote);
    }

    public ModelCardDto enable(String modelId) {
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
                return buildSingleCard(target);
            }
            throw new IllegalStateException("同类模型正在启动中，请等待当前启动完成");
        }

        activationErrors.remove(target.id());

        if (target.loaded()) {
            settingService.upsert(settingKey, target.id());
            return buildSingleCard(target);
        }

        PendingActivation pending = new PendingActivation(target.id(), activationSeq.incrementAndGet());
        PendingActivation race = activatingByType.putIfAbsent(normalizedType, pending);
        if (race != null) {
            if (race.modelId().equals(target.id())) {
                return buildSingleCard(target);
            }
            throw new IllegalStateException("同类模型正在启动中，请等待当前启动完成");
        }

        Thread.ofVirtual()
                .name("model-activate-" + target.id())
                .start(() -> executeActivation(target.id(), normalizedType, settingKey, pending));

        return buildSingleCard(target);
    }

    public ModelCardDto disable(String modelId) {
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
        return buildSingleCard(info);
    }

    public ModelCardDto delete(String modelId) {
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
        return buildSingleCard(info);
    }

    // ==================== Internal Helpers ====================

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
            }
        } catch (Exception ex) {
            String errMsg = extractError(ex);
            activationErrors.put(modelId, errMsg);
            log.warn("Model {} activation failed (active model unchanged): {}", modelId, errMsg);
        } finally {
            activatingByType.remove(normalizedType, pending);
        }
    }

    private List<RemoteModelInfo> fetchRemoteModelsResilient() {
        List<RemoteModelInfo> cached = lastKnownRemoteModels.get();
        boolean hasActivating = !activatingByType.isEmpty() || loadingModelId.get() != null;
        boolean hasDownloading = cached != null && cached.stream().anyMatch(m -> "DOWNLOADING".equalsIgnoreCase(m.state()));

        if (hasActivating && !hasDownloading && cached != null && !cached.isEmpty()) {
            return cached;
        }

        try {
            List<RemoteModelInfo> fresh = client.listModels();
            lastKnownRemoteModels.set(fresh);
            return fresh;
        } catch (RestClientException ex) {
            if (hasActivating && cached != null && !cached.isEmpty()) {
                log.debug("Inference busy loading model, serving cached model snapshot");
                return cached;
            }
            throw ex;
        }
    }

    private RemoteRuntimeInfo fetchRuntimeInfoResilient() {
        boolean hasActivating = !activatingByType.isEmpty() || loadingModelId.get() != null;
        RemoteRuntimeInfo cached = lastKnownRuntime.get();
        if (hasActivating && cached != null) {
            return cached;
        }
        try {
            RemoteRuntimeInfo fresh = client.getRuntimeInfo();
            if (fresh != null) {
                lastKnownRuntime.set(fresh);
            }
            return fresh;
        } catch (Exception ex) {
            return cached;
        }
    }

    private Map<String, JobCounts> loadJobCountsByModel() {
        List<Object[]> rows = analysisJobRepository.countGroupedByModelAndStatus(
                List.of(AnalysisJobStatus.PENDING, AnalysisJobStatus.RUNNING, AnalysisJobStatus.FAILED)
        );
        Map<String, long[]> acc = new HashMap<>();
        for (Object[] row : rows) {
            if (row == null || row.length < 3 || row[0] == null || row[1] == null) continue;
            String modelId = String.valueOf(row[0]);
            AnalysisJobStatus status = (AnalysisJobStatus) row[1];
            long count = ((Number) row[2]).longValue();
            long[] bucket = acc.computeIfAbsent(modelId, k -> new long[3]);
            if (status == AnalysisJobStatus.PENDING) bucket[0] = count;
            else if (status == AnalysisJobStatus.RUNNING) bucket[1] = count;
            else if (status == AnalysisJobStatus.FAILED) bucket[2] = count;
        }
        Map<String, JobCounts> result = new HashMap<>();
        acc.forEach((k, v) -> result.put(k, new JobCounts(v[0], v[1], v[2])));
        return result;
    }

    private ModelCardDto buildSingleCard(RemoteModelInfo item) {
        long totalImages = imageRepository.count();
        long taggedImages = totalImages > 0 ? imageRepository.countImagesWithAiTags() : 0L;
        JobCounts counts = loadJobCountsByModel().getOrDefault(item.id(), JobCounts.ZERO);
        return toCardDto(item, settingService.getActiveEmbeddingId(), settingService.getActiveTaggerId(),
                totalImages, taggedImages, counts);
    }

    private ModelCardDto toCardDto(
            RemoteModelInfo item,
            String activeEmb,
            String activeTagger,
            long totalImages,
            long taggedImages,
            JobCounts jobCounts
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

        boolean computing = item.activeRequests() > 0 || jobCounts.running() > 0;

        return new ModelCardDto(
                item.id(),
                item.name(),
                item.type(),
                item.dimension(),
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
                item.diskBytes(),
                item.runtimeMemoryBytes(),
                computing,
                item.activeRequests(),
                item.queuedRequests(),
                jobCounts.pending(),
                jobCounts.running(),
                jobCounts.failed(),
                indexed,
                totalImages
        );
    }

    private void runBootstrapPipeline() {
        try {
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
            fetchRuntimeInfoResilient();

            if (allDownloaded(models) && allLoaded(models)) {
                commitReady();
                return;
            }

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
                        updateCachedModel(started, false);
                    } catch (Exception ex) {
                        String msg = extractError(ex);
                        modelErrors.put(m.id(), msg);
                        triggerFailed = true;
                        log.warn("Failed to start download for {}: {}", m.id(), msg);
                    }
                }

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

            phase.set("LOADING");
            for (RemoteModelInfo m : models) {
                if (m.loaded()) {
                    continue;
                }
                loadingModelId.set(m.id());
                try {
                    RemoteModelInfo loaded = client.loadModelBlocking(m.id());
                    if (loaded != null) {
                        updateCachedModel(loaded, false);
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

            try {
                lastKnownRemoteModels.set(client.listModels());
                fetchRuntimeInfoResilient();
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
        if (!StringUtils.hasText(settingService.getActiveEmbeddingId())) {
            settingService.upsert(SettingService.ACTIVE_EMBEDDING_ID, DEFAULT_EMBEDDING_ID);
        }
        if (!StringUtils.hasText(settingService.getActiveTaggerId())) {
            settingService.upsert(SettingService.ACTIVE_TAGGER_ID, DEFAULT_TAGGER_ID);
        }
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

    private void updateCachedModel(RemoteModelInfo updated, boolean unloadOtherSameType) {
        if (updated == null) {
            return;
        }
        lastKnownRemoteModels.updateAndGet(current -> current.stream()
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
                                item.downloadedBytes(), item.totalBytes(), item.currentFile(), item.errorMessage(),
                                item.diskBytes(), 0L, 0, 0
                        );
                    }
                    return item;
                })
                .toList());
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
