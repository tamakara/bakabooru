package com.tamakara.bakabooru.module.search.service;

import com.tamakara.bakabooru.module.storage.service.MediaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HybridSearchRepositoryTest {

    @Mock
    private NamedParameterJdbcTemplate jdbcTemplate;
    @Mock
    private MediaService mediaService;

    private HybridSearchRepository repository;

    @BeforeEach
    void setUp() {
        repository = new HybridSearchRepository(jdbcTemplate, mediaService);
        when(jdbcTemplate.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
    }

    @Test
    void searchKeywordFormatsTrigramOperatorCleanly() {
        repository.searchKeyword("夕阳", HybridSearchRepository.HardFilterCriteria.empty(), "similarity", "DESC", null, 25, 0);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        assertThat(sqlCaptor.getValue())
                .contains("LOWER(t.name) % :queryLower")
                .contains("LOWER(i.title) % :queryLower")
                .doesNotContain("%%");
    }

    @Test
    void searchHybridRrfFormatsTrigramAndHnswPredicatesCleanly() {
        var filter = new HybridSearchRepository.HardFilterCriteria(
                "sunset", Set.of(), Set.of(), "NORMAL", 512000L, 2097152L, 1920, null, Set.of("LANDSCAPE", "SQUARE")
        );
        repository.searchHybridRrf(
                "海边", List.of(0.1f, 0.2f), "siglip2-base-patch16-224", 768,
                filter, 0.8, "createdAt", "DESC", null, 25, 0
        );

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        assertThat(sqlCaptor.getValue())
                .contains("LOWER(t.name) % :queryLower")
                .contains("LOWER(i.file_name) LIKE :filenameLike")
                .contains("ev.embedding::vector(768)")
                .contains("ev.model_id = 'siglip2-base-patch16-224'")
                .contains("i.size >= :minSize")
                .contains("i.size < :maxSize")
                .contains("GREATEST(i.width, i.height) >= :minLongEdge")
                .contains("i.width > i.height * 1.05")
                .contains("ORDER BY i.created_at DESC, i.id DESC")
                .doesNotContain("%%");
    }
}
