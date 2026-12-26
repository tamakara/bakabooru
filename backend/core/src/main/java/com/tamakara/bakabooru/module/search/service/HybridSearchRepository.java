package com.tamakara.bakabooru.module.search.service;

import com.tamakara.bakabooru.module.image.dto.ImageThumbnailDto;
import com.tamakara.bakabooru.module.storage.service.MediaService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.sql.Array;
import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;

@Repository
@RequiredArgsConstructor
public class HybridSearchRepository {

    private static final double RRF_K = 60.0;
    private static final double VECTOR_WEIGHT = 1.0;
    private static final double LEXICAL_WEIGHT = 0.7;

    private static final Set<String> VALID_STATUSES = Set.of("NORMAL", "ANALYZING", "ERROR");
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "title", "i.title",
            "viewCount", "i.view_count",
            "createdAt", "i.created_at",
            "updatedAt", "i.updated_at"
    );

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final MediaService mediaService;

    public record HardFilterCriteria(
            String filename,
            Set<String> positiveTags,
            Set<String> negativeTags,
            String status,
            Long minSize,
            Long maxSize,
            Integer minLongEdge,
            Integer maxLongEdge,
            Set<String> orientations
    ) {
        public static HardFilterCriteria empty() {
            return new HardFilterCriteria(null, Set.of(), Set.of(), null, null, null, null, null, Set.of());
        }
    }

    public List<ImageThumbnailDto> browse(
            HardFilterCriteria filter,
            String sortProperty,
            String sortDirection,
            String randomSeed,
            int limit,
            int offset
    ) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limit", limit)
                .addValue("offset", offset);
        List<String> predicates = new ArrayList<>();
        predicates.add("1 = 1");
        if (!applyHardFilters(filter, predicates, params)) {
            return List.of();
        }

        String sql = """
                SELECT i.id, i.title, i.hash, i.extension, i.width, i.height, i.status,
                       NULL::double precision AS score,
                       COALESCE((SELECT array_agg(e.model_id ORDER BY e.model_id)
                                 FROM image_embeddings e
                                 WHERE e.image_id = i.id AND e.status = 'READY'), ARRAY[]::text[]) AS indexed_models
                FROM images i
                WHERE %s
                %s
                LIMIT :limit OFFSET :offset
                """.formatted(String.join(" AND ", predicates), buildBrowseOrderBy(sortProperty, sortDirection, randomSeed));
        return jdbcTemplate.query(sql, params, rowMapper());
    }

    public List<ImageThumbnailDto> searchKeyword(
            String query,
            HardFilterCriteria filter,
            String sortProperty,
            String sortDirection,
            String randomSeed,
            int limit,
            int offset
    ) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limit", limit)
                .addValue("offset", offset);
        List<String> predicates = new ArrayList<>();
        predicates.add("1 = 1");
        if (!applyHardFilters(filter, predicates, params)) {
            return List.of();
        }

        String qLower = query.trim().toLowerCase();
        params.addValue("queryLower", qLower);
        params.addValue("queryLike", "%" + escapeLike(qLower) + "%");

        String sql = """
                WITH scored AS (
                    SELECT i.id,
                           GREATEST(
                               similarity(LOWER(i.title), :queryLower),
                               similarity(LOWER(i.file_name), :queryLower),
                               CASE WHEN LOWER(i.title) LIKE :queryLike ESCAPE '\\' OR LOWER(i.file_name) LIKE :queryLike ESCAPE '\\' THEN 0.8 ELSE 0.0 END,
                               COALESCE((
                                   SELECT MAX(CASE
                                       WHEN LOWER(t.name) = :queryLower THEN 1.0
                                       WHEN LOWER(t.name) LIKE :queryLike ESCAPE '\\' THEN 0.75
                                       ELSE similarity(LOWER(t.name), :queryLower)
                                   END)
                                   FROM image_tag_relation itr
                                   JOIN tags t ON t.id = itr.tag_id
                                   WHERE itr.image_id = i.id
                                     AND (LOWER(t.name) LIKE :queryLike ESCAPE '\\' OR LOWER(t.name) %% :queryLower)
                               ), 0.0)
                           ) AS score
                    FROM images i
                    WHERE %s
                      AND (
                          LOWER(i.title) LIKE :queryLike ESCAPE '\\'
                          OR LOWER(i.file_name) LIKE :queryLike ESCAPE '\\'
                          OR LOWER(i.title) %% :queryLower
                          OR LOWER(i.file_name) %% :queryLower
                          OR EXISTS (
                              SELECT 1 FROM image_tag_relation itr
                              JOIN tags t ON t.id = itr.tag_id
                              WHERE itr.image_id = i.id
                                AND (LOWER(t.name) LIKE :queryLike ESCAPE '\\' OR LOWER(t.name) %% :queryLower)
                          )
                      )
                )
                SELECT i.id, i.title, i.hash, i.extension, i.width, i.height, i.status, s.score,
                       COALESCE((SELECT array_agg(e.model_id ORDER BY e.model_id)
                                 FROM image_embeddings e
                                 WHERE e.image_id = i.id AND e.status = 'READY'), ARRAY[]::text[]) AS indexed_models
                FROM scored s
                JOIN images i ON i.id = s.id
                WHERE s.score > 0
                %s
                LIMIT :limit OFFSET :offset
                """.formatted(
                String.join(" AND ", predicates),
                buildSearchOrderBy("s.score DESC, i.id DESC", "s.score ASC, i.id ASC", sortProperty, sortDirection, randomSeed)
        );

        return jdbcTemplate.query(sql, params, rowMapper());
    }

    @Transactional(readOnly = true)
    public List<ImageThumbnailDto> searchSemantic(
            List<Float> queryVector,
            String modelId,
            Integer fixedDimension,
            HardFilterCriteria filter,
            Double maxDistance,
            Long excludeImageId,
            String sortProperty,
            String sortDirection,
            String randomSeed,
            int limit,
            int offset
    ) {
        int candidateK = Math.max(500, (offset + limit) * 4);
        configureHnswSearch(Math.min(400, Math.max(200, offset + limit + 50)));

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("embedding", toVectorLiteral(queryVector))
                .addValue("candidateK", candidateK)
                .addValue("limit", limit)
                .addValue("offset", offset);

        List<String> predicates = new ArrayList<>();
        predicates.add("1 = 1");
        if (!applyHardFilters(filter, predicates, params)) {
            return List.of();
        }
        if (excludeImageId != null) {
            predicates.add("i.id <> :excludeImageId");
            params.addValue("excludeImageId", excludeImageId);
        }

        VectorIndexClause idx = buildVectorClause(modelId, fixedDimension, params);
        boolean isDefaultSimilarityDesc = (!StringUtils.hasText(sortProperty)
                || "similarity".equalsIgnoreCase(sortProperty)
                || "relevance".equalsIgnoreCase(sortProperty))
                && !"ASC".equalsIgnoreCase(sortDirection);

        if (isDefaultSimilarityDesc) {
            if (maxDistance != null) {
                predicates.add(idx.distanceExpr() + " <= :maxDistance");
                params.addValue("maxDistance", maxDistance);
            }
            String sql = """
                    SELECT i.id, i.title, i.hash, i.extension, i.width, i.height, i.status,
                           GREATEST(0.0, 1.0 - (%s)) AS score,
                           COALESCE((SELECT array_agg(e.model_id ORDER BY e.model_id)
                                     FROM image_embeddings e
                                     WHERE e.image_id = i.id AND e.status = 'READY'), ARRAY[]::text[]) AS indexed_models
                    FROM image_embeddings ev
                    JOIN images i ON i.id = ev.image_id
                    WHERE %s
                      AND ev.status = 'READY'
                      AND ev.embedding IS NOT NULL
                      AND %s
                    ORDER BY %s ASC
                    LIMIT :limit OFFSET :offset
                    """.formatted(
                    idx.distanceExpr(),
                    idx.modelPredicate(),
                    String.join(" AND ", predicates),
                    idx.distanceExpr()
            );
            return jdbcTemplate.query(sql, params, rowMapper());
        }

        if (maxDistance != null) {
            predicates.add("vc.distance <= :maxDistance");
            params.addValue("maxDistance", maxDistance);
        }

        String sql = """
                WITH vec_candidates AS (
                    SELECT ev.image_id,
                           %s AS distance
                    FROM image_embeddings ev
                    WHERE %s
                      AND ev.status = 'READY'
                      AND ev.embedding IS NOT NULL
                    ORDER BY %s ASC
                    LIMIT :candidateK
                )
                SELECT i.id, i.title, i.hash, i.extension, i.width, i.height, i.status,
                       GREATEST(0.0, 1.0 - vc.distance) AS score,
                       COALESCE((SELECT array_agg(e.model_id ORDER BY e.model_id)
                                 FROM image_embeddings e
                                 WHERE e.image_id = i.id AND e.status = 'READY'), ARRAY[]::text[]) AS indexed_models
                FROM vec_candidates vc
                JOIN images i ON i.id = vc.image_id
                WHERE %s
                %s
                LIMIT :limit OFFSET :offset
                """.formatted(
                idx.distanceExpr(),
                idx.modelPredicate(),
                idx.distanceExpr(),
                String.join(" AND ", predicates),
                buildSearchOrderBy("vc.distance ASC, i.id ASC", "vc.distance DESC, i.id DESC", sortProperty, sortDirection, randomSeed)
        );

        return jdbcTemplate.query(sql, params, rowMapper());
    }

    @Transactional(readOnly = true)
    public List<ImageThumbnailDto> searchHybridRrf(
            String query,
            List<Float> queryVector,
            String modelId,
            Integer fixedDimension,
            HardFilterCriteria filter,
            Double maxDistance,
            String sortProperty,
            String sortDirection,
            String randomSeed,
            int limit,
            int offset
    ) {
        String qLower = query.trim().toLowerCase();
        int candidateK = Math.max(500, (offset + limit) * 4);
        configureHnswSearch(Math.min(400, Math.max(200, offset + limit + 50)));
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("embedding", toVectorLiteral(queryVector))
                .addValue("queryLower", qLower)
                .addValue("queryLike", "%" + escapeLike(qLower) + "%")
                .addValue("candidateK", candidateK)
                .addValue("rrfK", RRF_K)
                .addValue("vecWeight", VECTOR_WEIGHT)
                .addValue("lexWeight", LEXICAL_WEIGHT)
                .addValue("limit", limit)
                .addValue("offset", offset);

        List<String> predicates = new ArrayList<>();
        predicates.add("1 = 1");
        if (!applyHardFilters(filter, predicates, params)) {
            return List.of();
        }
        String hardWhere = String.join(" AND ", predicates);

        String distanceGuard = "";
        if (maxDistance != null) {
            distanceGuard = " AND vc.distance <= :maxDistance";
            params.addValue("maxDistance", maxDistance);
        }

        VectorIndexClause idx = buildVectorClause(modelId, fixedDimension, params);

        String sql = """
                WITH vec_candidates AS (
                    SELECT ev.image_id,
                           %s AS distance
                    FROM image_embeddings ev
                    WHERE %s
                      AND ev.status = 'READY'
                      AND ev.embedding IS NOT NULL
                    ORDER BY %s ASC
                    LIMIT :candidateK
                ),
                vec_ranked AS (
                    SELECT vc.image_id,
                           ROW_NUMBER() OVER (ORDER BY vc.distance ASC, vc.image_id ASC) AS v_rank
                    FROM vec_candidates vc
                    JOIN images i ON i.id = vc.image_id
                    WHERE %s%s
                ),
                lex_scored AS (
                    SELECT i.id AS image_id,
                           GREATEST(
                               similarity(LOWER(i.title), :queryLower),
                               similarity(LOWER(i.file_name), :queryLower),
                               CASE WHEN LOWER(i.title) LIKE :queryLike ESCAPE '\\' OR LOWER(i.file_name) LIKE :queryLike ESCAPE '\\' THEN 0.8 ELSE 0.0 END,
                               COALESCE((
                                   SELECT MAX(CASE
                                       WHEN LOWER(t.name) = :queryLower THEN 1.0
                                       WHEN LOWER(t.name) LIKE :queryLike ESCAPE '\\' THEN 0.75
                                       ELSE similarity(LOWER(t.name), :queryLower)
                                   END)
                                   FROM image_tag_relation itr
                                   JOIN tags t ON t.id = itr.tag_id
                                   WHERE itr.image_id = i.id
                                     AND (LOWER(t.name) LIKE :queryLike ESCAPE '\\' OR LOWER(t.name) %% :queryLower)
                               ), 0.0)
                           ) AS lex_score
                    FROM images i
                    WHERE %s
                      AND (
                          LOWER(i.title) LIKE :queryLike ESCAPE '\\'
                          OR LOWER(i.file_name) LIKE :queryLike ESCAPE '\\'
                          OR LOWER(i.title) %% :queryLower
                          OR LOWER(i.file_name) %% :queryLower
                          OR EXISTS (
                              SELECT 1 FROM image_tag_relation itr
                              JOIN tags t ON t.id = itr.tag_id
                              WHERE itr.image_id = i.id
                                AND (LOWER(t.name) LIKE :queryLike ESCAPE '\\' OR LOWER(t.name) %% :queryLower)
                          )
                      )
                ),
                lex_ranked AS (
                    SELECT image_id,
                           ROW_NUMBER() OVER (ORDER BY lex_score DESC, image_id DESC) AS l_rank
                    FROM lex_scored
                    WHERE lex_score > 0
                    LIMIT :candidateK
                ),
                fused AS (
                    SELECT COALESCE(v.image_id, l.image_id) AS image_id,
                           (COALESCE(:vecWeight / (:rrfK + v.v_rank), 0.0)
                            + COALESCE(:lexWeight / (:rrfK + l.l_rank), 0.0)) AS score
                    FROM vec_ranked v
                    FULL OUTER JOIN lex_ranked l ON v.image_id = l.image_id
                )
                SELECT i.id, i.title, i.hash, i.extension, i.width, i.height, i.status, f.score,
                       COALESCE((SELECT array_agg(e.model_id ORDER BY e.model_id)
                                 FROM image_embeddings e
                                 WHERE e.image_id = i.id AND e.status = 'READY'), ARRAY[]::text[]) AS indexed_models
                FROM fused f
                JOIN images i ON i.id = f.image_id
                %s
                LIMIT :limit OFFSET :offset
                """.formatted(
                idx.distanceExpr(),
                idx.modelPredicate(),
                idx.distanceExpr(),
                hardWhere,
                distanceGuard,
                hardWhere,
                buildSearchOrderBy("f.score DESC, i.id DESC", "f.score ASC, i.id ASC", sortProperty, sortDirection, randomSeed)
        );

        return jdbcTemplate.query(sql, params, rowMapper());
    }

    /**
     * When fixedDimension is known for a built-in model (validated strict identifier),
     * emit the exact partial expression predicate so PostgreSQL always picks the HNSW index
     * even under generic prepared statement plans.
     */
    private void configureHnswSearch(int efSearch) {
        if (jdbcTemplate.getJdbcTemplate() == null) {
            return;
        }
        jdbcTemplate.getJdbcTemplate().execute("SET LOCAL hnsw.ef_search = " + efSearch);
        jdbcTemplate.getJdbcTemplate().execute("SET LOCAL hnsw.iterative_scan = relaxed_order");
        jdbcTemplate.getJdbcTemplate().execute("SET LOCAL hnsw.max_scan_tuples = 2000");
    }

    private VectorIndexClause buildVectorClause(String modelId, Integer fixedDimension, MapSqlParameterSource params) {
        if (fixedDimension != null && fixedDimension > 0 && modelId.matches("[a-z0-9._-]+")) {
            String dist = "(ev.embedding::vector(" + fixedDimension + ")) <=> CAST(:embedding AS vector(" + fixedDimension + "))";
            String pred = "ev.model_id = '" + modelId + "'";
            return new VectorIndexClause(dist, pred);
        }
        params.addValue("modelId", modelId);
        return new VectorIndexClause("ev.embedding <=> CAST(:embedding AS vector)", "ev.model_id = :modelId");
    }

    private boolean applyHardFilters(
            HardFilterCriteria filter,
            List<String> predicates,
            MapSqlParameterSource params
    ) {
        if (filter == null) {
            return true;
        }
        if (StringUtils.hasText(filter.filename())) {
            String fnLike = "%" + escapeLike(filter.filename().trim().toLowerCase()) + "%";
            predicates.add("(LOWER(i.file_name) LIKE :filenameLike ESCAPE '\\' OR LOWER(i.title) LIKE :filenameLike ESCAPE '\\')");
            params.addValue("filenameLike", fnLike);
        }
        if (StringUtils.hasText(filter.status())) {
            String norm = filter.status().trim().toUpperCase();
            if (VALID_STATUSES.contains(norm)) {
                predicates.add("i.status = :imageStatus");
                params.addValue("imageStatus", norm);
            }
        }
        if (filter.minSize() != null && filter.minSize() > 0) {
            predicates.add("i.size >= :minSize");
            params.addValue("minSize", filter.minSize());
        }
        if (filter.maxSize() != null && filter.maxSize() > 0) {
            predicates.add("i.size < :maxSize");
            params.addValue("maxSize", filter.maxSize());
        }
        if (filter.minLongEdge() != null && filter.minLongEdge() > 0) {
            predicates.add("GREATEST(i.width, i.height) >= :minLongEdge");
            params.addValue("minLongEdge", filter.minLongEdge());
        }
        if (filter.maxLongEdge() != null && filter.maxLongEdge() > 0) {
            predicates.add("GREATEST(i.width, i.height) < :maxLongEdge");
            params.addValue("maxLongEdge", filter.maxLongEdge());
        }
        if (filter.orientations() != null && !filter.orientations().isEmpty()) {
            List<String> oriClauses = new ArrayList<>();
            for (String raw : filter.orientations()) {
                if (raw == null) continue;
                switch (raw.trim().toUpperCase()) {
                    case "LANDSCAPE" -> oriClauses.add("i.width > i.height * 1.05");
                    case "PORTRAIT" -> oriClauses.add("i.height > i.width * 1.05");
                    case "SQUARE" -> oriClauses.add("ABS(i.width - i.height) <= GREATEST(i.width, i.height) * 0.05");
                    default -> {
                    }
                }
            }
            if (!oriClauses.isEmpty() && oriClauses.size() < 3) {
                predicates.add("(" + String.join(" OR ", oriClauses) + ")");
            }
        }
        Set<String> positiveTags = filter.positiveTags();
        List<Long> positiveIds = resolveTagIds(positiveTags);
        if (positiveTags != null && !positiveTags.isEmpty() && positiveIds.size() != positiveTags.size()) {
            return false;
        }
        if (!positiveIds.isEmpty()) {
            predicates.add("""
                    i.id IN (
                        SELECT itr_p.image_id
                        FROM image_tag_relation itr_p
                        WHERE itr_p.tag_id IN (:positiveTagIds)
                        GROUP BY itr_p.image_id
                        HAVING COUNT(DISTINCT itr_p.tag_id) = :positiveTagCount
                    )
                    """);
            params.addValue("positiveTagIds", positiveIds);
            params.addValue("positiveTagCount", positiveIds.size());
        }
        List<Long> negativeIds = resolveTagIds(filter.negativeTags());
        if (!negativeIds.isEmpty()) {
            predicates.add("""
                    NOT EXISTS (
                        SELECT 1
                        FROM image_tag_relation itr_n
                        WHERE itr_n.image_id = i.id AND itr_n.tag_id IN (:negativeTagIds)
                    )
                    """);
            params.addValue("negativeTagIds", negativeIds);
        }
        return true;
    }

    private List<Long> resolveTagIds(Set<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return List.of();
        }
        List<String> names = tags.stream().filter(StringUtils::hasText).map(String::trim).toList();
        if (names.isEmpty()) {
            return List.of();
        }
        return jdbcTemplate.queryForList(
                "SELECT id FROM tags WHERE name IN (:names)",
                new MapSqlParameterSource("names", names),
                Long.class
        );
    }

    private String buildSearchOrderBy(
            String descOrderExpr,
            String ascOrderExpr,
            String sortProperty,
            String sortDirection,
            String randomSeed
    ) {
        if (!StringUtils.hasText(sortProperty)
                || "similarity".equalsIgnoreCase(sortProperty)
                || "relevance".equalsIgnoreCase(sortProperty)) {
            return "ORDER BY " + ("ASC".equalsIgnoreCase(sortDirection) ? ascOrderExpr : descOrderExpr);
        }
        return buildBrowseOrderBy(sortProperty, sortDirection, randomSeed);
    }

    private String buildBrowseOrderBy(String sortProperty, String sortDirection, String randomSeed) {
        if ("random".equalsIgnoreCase(sortProperty) && StringUtils.hasText(randomSeed)) {
            int seed = randomSeed.hashCode();
            if (seed == 0) seed = 1;
            return "ORDER BY ABS(MOD((i.id * " + seed + ")::bigint, 2147483647::bigint)) ASC";
        }
        String col = SORT_COLUMNS.getOrDefault(sortProperty == null ? "createdAt" : sortProperty, "i.created_at");
        String dir = "ASC".equalsIgnoreCase(sortDirection) ? "ASC" : "DESC";
        return "ORDER BY " + col + " " + dir + ", i.id DESC";
    }

    private RowMapper<ImageThumbnailDto> rowMapper() {
        return (rs, rowNum) -> {
            Long id = rs.getLong("id");
            String title = rs.getString("title");
            String hash = rs.getString("hash");
            String ext = rs.getString("extension");
            Double scoreObj = rs.getObject("score") != null ? rs.getDouble("score") : null;
            List<String> models = List.of();
            try {
                Array arr = rs.getArray("indexed_models");
                if (arr != null) {
                    models = Arrays.asList((String[]) arr.getArray());
                }
            } catch (SQLException ignored) {
                // ignore
            }
            return new ImageThumbnailDto(
                    id,
                    title,
                    ext,
                    rs.getInt("width"),
                    rs.getInt("height"),
                    rs.getString("status"),
                    mediaService.buildThumbnailUrl(hash),
                    mediaService.buildOriginalUrl(hash, id, title, ext),
                    scoreObj,
                    models
            );
        };
    }

    private String escapeLike(String input) {
        return input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private String toVectorLiteral(List<Float> vec) {
        return vec.stream().map(String::valueOf).collect(Collectors.joining(",", "[", "]"));
    }

    private record VectorIndexClause(String distanceExpr, String modelPredicate) {
    }
}
