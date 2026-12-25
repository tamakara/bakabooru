package com.tamakara.bakabooru.module.search.service;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.tamakara.bakabooru.module.image.dto.ImageThumbnailDto;
import com.tamakara.bakabooru.module.image.repository.ImageEmbeddingRepository;
import com.tamakara.bakabooru.module.model.client.InferenceClient;
import com.tamakara.bakabooru.module.model.service.ModelService;
import com.tamakara.bakabooru.module.search.dto.SearchRequestDto;
import com.tamakara.bakabooru.module.search.dto.SearchResultDto;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SearchServiceTest {

    @Test
    void degradesGracefullyWhenModelManagerFails() {
        HybridSearchRepository repo = mock(HybridSearchRepository.class);
        ImageEmbeddingRepository embRepo = mock(ImageEmbeddingRepository.class);
        InferenceClient client = mock(InferenceClient.class);
        ModelService modelService = mock(ModelService.class);
        SettingService settings = mock(SettingService.class);

        when(settings.getActiveEmbeddingId()).thenReturn("siglip2-base-patch16-224");
        when(client.encodeText(anyString(), anyString())).thenThrow(new RuntimeException("connection refused"));
        ImageThumbnailDto fallback = new ImageThumbnailDto(1L, "海边日落", "jpg", 1920, 1080, "NORMAL", "/t", "/o", 0.8, List.of());
        when(repo.searchKeyword(eq("日落"), anySet(), anySet(), isNull(), eq(25), eq(0))).thenReturn(List.of(fallback));

        SearchService service = new SearchService(repo, embRepo, client, modelService, settings, Caffeine.newBuilder().build());
        SearchRequestDto req = new SearchRequestDto();
        req.setQuery("日落");
        req.setMode("HYBRID");

        SearchResultDto<ImageThumbnailDto> res = service.search(req);
        assertThat(res.degraded()).isTrue();
        assertThat(res.mode()).isEqualTo("KEYWORD");
        assertThat(res.content()).hasSize(1);
    }

    @Test
    void cachesQueryEmbeddingsAcrossRepeatedSearches() {
        HybridSearchRepository repo = mock(HybridSearchRepository.class);
        ImageEmbeddingRepository embRepo = mock(ImageEmbeddingRepository.class);
        InferenceClient client = mock(InferenceClient.class);
        ModelService modelService = mock(ModelService.class);
        SettingService settings = mock(SettingService.class);

        when(settings.getActiveEmbeddingId()).thenReturn("siglip2-base-patch16-224");
        when(modelService.dimensionOf("siglip2-base-patch16-224")).thenReturn(768);
        when(client.encodeText("blue sky", "siglip2-base-patch16-224"))
                .thenReturn(new InferenceClient.EmbeddingResponse("siglip2-base-patch16-224", 2, List.of(0.6, 0.8)));
        when(repo.searchHybridRrf(anyString(), anyList(), eq("siglip2-base-patch16-224"), eq(768),
                anySet(), anySet(), isNull(), isNull(), anyInt(), anyInt())).thenReturn(List.of());

        SearchService service = new SearchService(repo, embRepo, client, modelService, settings, Caffeine.newBuilder().build());
        SearchRequestDto req = new SearchRequestDto();
        req.setQuery("blue sky");
        req.setMode("HYBRID");

        service.search(req);
        service.search(req);

        verify(client, times(1)).encodeText("blue sky", "siglip2-base-patch16-224");
    }
}
