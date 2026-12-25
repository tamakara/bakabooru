package com.tamakara.bakabooru.module.image.controller;

import com.tamakara.bakabooru.module.image.dto.TagDto;
import com.tamakara.bakabooru.module.image.service.TagService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/tags")
@RequiredArgsConstructor
public class TagController {

    private final TagService tagService;

    @GetMapping
    public List<TagDto> search(
            @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "20") int limit
    ) {
        return tagService.search(query, limit);
    }
}
