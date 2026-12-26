package com.tamakara.bakabooru.module.search.controller;

import com.tamakara.bakabooru.module.image.dto.ImageThumbnailDto;
import com.tamakara.bakabooru.module.search.dto.SearchRequestDto;
import com.tamakara.bakabooru.module.search.dto.SearchResultDto;
import com.tamakara.bakabooru.module.search.service.SearchService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@RestController
@RequestMapping("/api/search")
@RequiredArgsConstructor
public class SearchController {

    private final SearchService searchService;

    @PostMapping
    public SearchResultDto<ImageThumbnailDto> search(@RequestBody SearchRequestDto request) {
        return searchService.search(request == null ? new SearchRequestDto() : request);
    }

    @PostMapping(path = "/image", consumes = "multipart/form-data")
    public SearchResultDto<ImageThumbnailDto> searchByImage(
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false, defaultValue = "0.0") Double threshold,
            @RequestParam(required = false) String filename,
            @RequestParam(required = false) String tags,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long minSize,
            @RequestParam(required = false) Long maxSize,
            @RequestParam(required = false) Integer minLongEdge,
            @RequestParam(required = false) Integer maxLongEdge,
            @RequestParam(required = false) java.util.List<String> orientations,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String randomSeed,
            @RequestParam(required = false, defaultValue = "0") Integer page,
            @RequestParam(required = false, defaultValue = "24") Integer size
    ) throws IOException {
        return searchService.searchByImage(
                file, threshold, filename, tags, status, minSize, maxSize, minLongEdge, maxLongEdge, orientations, sort, randomSeed, page, size
        );
    }

    @GetMapping("/similar/{imageId}")
    public SearchResultDto<ImageThumbnailDto> findSimilar(
            @PathVariable Long imageId,
            @RequestParam(required = false, defaultValue = "0.0") Double threshold,
            @RequestParam(required = false, defaultValue = "0") Integer page,
            @RequestParam(required = false, defaultValue = "24") Integer size
    ) {
        return searchService.findSimilar(imageId, threshold, page, size);
    }
}
