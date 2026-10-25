package com.tamakara.bakabooru.controller;

import com.tamakara.bakabooru.module.model.dto.ModelDto;
import com.tamakara.bakabooru.module.model.service.ModelManagerService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/ai/models")
@RequiredArgsConstructor
public class ModelManagerController {
    private final ModelManagerService service;

    @GetMapping
    public List<ModelDto> list() {
        return service.list();
    }

    @PostMapping("/{id}/download")
    public ModelDto download(@PathVariable String id) {
        return service.markDownloadStarted(id);
    }

    @PostMapping("/{id}/enable")
    public ModelDto enable(@PathVariable String id) {
        return service.enable(id);
    }

    @PutMapping("/{id}/concurrency")
    public ModelDto concurrency(@PathVariable String id, @RequestBody Map<String, Object> body) {
        Object value = body == null ? null : body.get("concurrency");
        if (value == null) throw new IllegalArgumentException("concurrency is required");
        return service.updateConcurrency(id, String.valueOf(value));
    }
}
