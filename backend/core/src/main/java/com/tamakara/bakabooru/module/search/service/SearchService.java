package com.tamakara.bakabooru.module.search.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.tamakara.bakabooru.module.image.dto.ImageThumbnailDto;
import com.tamakara.bakabooru.module.image.entity.ImageEmbedding;
import com.tamakara.bakabooru.module.image.repository.ImageEmbeddingRepository;
import com.tamakara.bakabooru.module.model.client.InferenceClient;
import com.tamakara.bakabooru.module.model.service.ModelService;
import com.tamakara.bakabooru.module.search.dto.SearchRequestDto;
import com.tamakara.bakabooru.module.search.dto.SearchResultDto;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.DoubleStream;

@Slf4j
@Service
@RequiredArgsConstructor
public class SearchService {

    private static final int MAX_PAGE_SIZE = 100;
    /** Calibrated default cosine similarity floor for SigLIP 2 text-to-image retrieval. */
    private static final double DEFAULT_TEXT_MIN_SIMILARITY = 0.09;

    private final HybridSearchRepository searchRepository;
    private final ImageEmbeddingRepository embeddingRepository;
    private final InferenceClient inferenceClient;
    private final ModelService modelService;
    private final SettingService settingService;
    private final Cache<String, List<Float>> queryEmbeddingCache;

    /**
     * Intentionally NOT @Transactional: remote text-embedding calls must never hold a DB connection.
     */
    public SearchResultDto<ImageThumbnailDto> search(SearchRequestDto request) {
        long start = System.currentTimeMillis();
        int page = request.getPage() == null ? 0 : Math.max(0, request.getPage());
        int size = request.getSize() == null ? 24 : Math.min(Math.max(1, request.getSize()), MAX_PAGE_SIZE);
        int offset = page * size;
        int fetchLimit = size + 1;

        HybridSearchRepository.HardFilterCriteria filter = buildFilter(
                request.getFilename(),
                request.getTags(),
                request.getStatus(),
                request.getMinSize(),
                request.getMaxSize(),
                request.getMinLongEdge(),
                request.getMaxLongEdge(),
                request.getOrientations()
        );

        String[] sort = parseSort(request.getSort());
        String query = request.getQuery() == null ? "" : request.getQuery().trim();
        if (!StringUtils.hasText(query)) {
            List<ImageThumbnailDto> rows = searchRepository.browse(
                    filter, sort[0], sort[1], request.getRandomSeed(), fetchLimit, offset
            );
            return buildResult(rows, page, size, "BROWSE", false, null, start);
        }

        String requestedMode = StringUtils.hasText(request.getMode())
                ? request.getMode().trim().toUpperCase()
                : "SEMANTIC";

        if ("KEYWORD".equals(requestedMode)) {
            List<ImageThumbnailDto> rows = searchRepository.searchKeyword(
                    query, filter, sort[0], sort[1], request.getRandomSeed(), fetchLimit, offset
            );
            return buildResult(rows, page, size, "KEYWORD", false, null, start);
        }

        String activeModel = settingService.getActiveEmbeddingId();
        if (!StringUtils.hasText(activeModel)) {
            if ("SEMANTIC".equals(requestedMode)) {
                return buildResult(List.of(), page, size, "SEMANTIC", true, "尚未启用语义检索模型，请先在模型页启用", start);
            }
            List<ImageThumbnailDto> rows = searchRepository.searchKeyword(
                    query, filter, sort[0], sort[1], request.getRandomSeed(), fetchLimit, offset
            );
            return buildResult(rows, page, size, "KEYWORD", true, "尚未启用语义模型，已自动切换为关键词/标签检索", start);
        }

        List<Float> vector;
        try {
            vector = getOrComputeTextEmbedding(query, activeModel);
        } catch (Exception ex) {
            log.warn("Semantic embedding failed for query '{}': {}", query, ex.getMessage());
            if ("SEMANTIC".equals(requestedMode)) {
                return buildResult(List.of(), page, size, "SEMANTIC", true, "语义推理服务暂不可用，请稍后重试", start);
            }
            List<ImageThumbnailDto> rows = searchRepository.searchKeyword(
                    query, filter, sort[0], sort[1], request.getRandomSeed(), fetchLimit, offset
            );
            return buildResult(rows, page, size, "KEYWORD", true, "语义推理服务暂不可用，已自动降级为关键词/标签检索", start);
        }

        Integer dim = modelService.dimensionOf(activeModel);
        double effectiveThreshold = request.getThreshold() != null ? request.getThreshold() : DEFAULT_TEXT_MIN_SIMILARITY;
        Double maxDistance = toMaxDistance(effectiveThreshold);

        List<ImageThumbnailDto> rows = "SEMANTIC".equals(requestedMode)
                ? searchRepository.searchSemantic(vector, activeModel, dim, filter, maxDistance, null,
                        sort[0], sort[1], request.getRandomSeed(), fetchLimit, offset)
                : searchRepository.searchHybridRrf(query, vector, activeModel, dim, filter, maxDistance,
                        sort[0], sort[1], request.getRandomSeed(), fetchLimit, offset);

        return buildResult(rows, page, size, requestedMode, false, null, start);
    }

    public SearchResultDto<ImageThumbnailDto> searchByImage(
            MultipartFile file,
            Double threshold,
            String filename,
            String tags,
            String status,
            Long minSize,
            Long maxSize,
            Integer minLongEdge,
            Integer maxLongEdge,
            List<String> orientations,
            String sortParam,
            String randomSeed,
            Integer page,
            Integer size
    ) throws IOException {
        long start = System.currentTimeMillis();
        int safePage = page == null ? 0 : Math.max(0, page);
        int safeSize = size == null ? 24 : Math.min(Math.max(1, size), MAX_PAGE_SIZE);

        String activeModel = settingService.getActiveEmbeddingId();
        if (!StringUtils.hasText(activeModel)) {
            throw new IllegalStateException("请先在模型页启用一个语义检索模型");
        }

        var resp = inferenceClient.encodeImageFile(file, activeModel);
        if (resp == null || resp.embedding() == null || resp.embedding().isEmpty()) {
            throw new IllegalStateException("图像向量提取失败");
        }
        List<Float> vector = resp.embedding().stream().map(Double::floatValue).toList();
        Integer dim = modelService.dimensionOf(activeModel);

        HybridSearchRepository.HardFilterCriteria filter = buildFilter(
                filename, tags, status, minSize, maxSize, minLongEdge, maxLongEdge, orientations
        );
        String[] sort = parseSort(StringUtils.hasText(sortParam) ? sortParam : "similarity,DESC");

        List<ImageThumbnailDto> rows = searchRepository.searchSemantic(
                vector, activeModel, dim, filter,
                toMaxDistance(threshold), null, sort[0], sort[1], randomSeed,
                safeSize + 1, safePage * safeSize
        );
        return buildResult(rows, safePage, safeSize, "IMAGE", false, null, start);
    }

    public SearchResultDto<ImageThumbnailDto> findSimilar(Long imageId, Double threshold, Integer page, Integer size) {
        long start = System.currentTimeMillis();
        int safePage = page == null ? 0 : Math.max(0, page);
        int safeSize = size == null ? 24 : Math.min(Math.max(1, size), MAX_PAGE_SIZE);

        String activeModel = settingService.getActiveEmbeddingId();
        if (!StringUtils.hasText(activeModel)) {
            throw new IllegalStateException("请先在设置页启用一个语义检索模型");
        }

        ImageEmbedding emb = embeddingRepository.findByImageIdAndModelId(imageId, activeModel)
                .filter(e -> "READY".equals(e.getStatus()) && e.getEmbedding() != null && e.getEmbedding().length > 0)
                .orElseThrow(() -> new IllegalStateException("该图片尚未建立当前模型的语义向量索引，请先在详情页触发向量分析"));

        List<Float> vector = DoubleStream.of(emb.getEmbedding()).mapToObj(d -> (float) d).toList();
        Integer dim = modelService.dimensionOf(activeModel);

        List<ImageThumbnailDto> rows = searchRepository.searchSemantic(
                vector, activeModel, dim, HybridSearchRepository.HardFilterCriteria.empty(),
                toMaxDistance(threshold), imageId, "similarity", "DESC", null, safeSize + 1, safePage * safeSize
        );
        return buildResult(rows, safePage, safeSize, "SIMILAR", false, null, start);
    }

    private List<Float> getOrComputeTextEmbedding(String query, String modelId) {
        String cacheKey = modelId + ":" + sha256Short(query.toLowerCase());
        List<Float> cached = queryEmbeddingCache.getIfPresent(cacheKey);
        if (cached != null) {
            return cached;
        }
        var resp = inferenceClient.encodeText(query, modelId);
        if (resp == null || resp.embedding() == null || resp.embedding().isEmpty()) {
            throw new IllegalStateException("文本向量提取返回空结果");
        }
        List<Float> computed = resp.embedding().stream().map(Double::floatValue).toList();
        queryEmbeddingCache.put(cacheKey, computed);
        return computed;
    }

    private SearchResultDto<ImageThumbnailDto> buildResult(
            List<ImageThumbnailDto> rows,
            int page,
            int size,
            String mode,
            boolean degraded,
            String degradedReason,
            long startMs
    ) {
        boolean hasNext = rows.size() > size;
        List<ImageThumbnailDto> pageItems = hasNext ? rows.subList(0, size) : rows;
        long elapsed = System.currentTimeMillis() - startMs;
        return new SearchResultDto<>(pageItems, page, size, hasNext, mode, degraded, degradedReason, elapsed);
    }

    private Double toMaxDistance(Double similarityThreshold) {
        if (similarityThreshold == null || similarityThreshold <= 0.0) {
            return null;
        }
        return Math.max(0.0, 1.0 - Math.min(1.0, similarityThreshold));
    }

    private String[] parseSort(String sort) {
        String raw = StringUtils.hasText(sort) ? sort : "createdAt,DESC";
        String[] parts = raw.split(",");
        String prop = parts.length > 0 && StringUtils.hasText(parts[0]) ? parts[0].trim() : "createdAt";
        String dir = parts.length > 1 && "ASC".equalsIgnoreCase(parts[1].trim()) ? "ASC" : "DESC";
        return new String[]{prop, dir};
    }

    private HybridSearchRepository.HardFilterCriteria buildFilter(
            String filename,
            String tags,
            String status,
            Long minSize,
            Long maxSize,
            Integer minLongEdge,
            Integer maxLongEdge,
            List<String> orientations
    ) {
        Set<String> positiveTags = new HashSet<>();
        Set<String> negativeTags = new HashSet<>();
        parseTags(tags, positiveTags, negativeTags);
        Set<String> oriSet = orientations == null ? Set.of() : new LinkedHashSet<>(orientations);
        String safeFilename = StringUtils.hasText(filename) ? filename.trim() : null;
        return new HybridSearchRepository.HardFilterCriteria(
                safeFilename, positiveTags, negativeTags, status, minSize, maxSize, minLongEdge, maxLongEdge, oriSet
        );
    }

    private void parseTags(String raw, Set<String> positive, Set<String> negative) {
        if (!StringUtils.hasText(raw)) {
            return;
        }
        for (String token : raw.trim().split("\\s+")) {
            if (token.startsWith("-") && token.length() > 1) {
                negative.add(token.substring(1));
            } else if (!token.isEmpty()) {
                positive.add(token);
            }
        }
    }

    private String sha256Short(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            return String.valueOf(text.hashCode());
        }
    }
}
