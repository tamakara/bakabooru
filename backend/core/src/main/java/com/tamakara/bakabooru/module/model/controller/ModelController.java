package com.tamakara.bakabooru.module.model.controller;

import com.tamakara.bakabooru.module.model.dto.ModelInfoDto;
import com.tamakara.bakabooru.module.model.service.ModelService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/models")
@RequiredArgsConstructor
public class ModelController {

    private final ModelService modelService;

    @GetMapping
    public List<ModelInfoDto> list() {
        return modelService.listModels();
    }

    @PostMapping("/{id}/download")
    public ModelInfoDto download(@PathVariable String id) {
        return modelService.download(id);
    }

    @PostMapping("/{id}/enable")
    public ModelInfoDto enable(@PathVariable String id) {
        return modelService.enable(id);
    }

    @PostMapping("/{id}/disable")
    public ModelInfoDto disable(@PathVariable String id) {
        return modelService.disable(id);
    }

    @PutMapping("/{id}/threshold")
    public ModelInfoDto updateThreshold(@PathVariable String id, @RequestBody Map<String, Double> body) {
        Double threshold = body != null ? body.get("threshold") : null;
        if (threshold == null) {
            throw new IllegalArgumentException("请提供有效的 threshold 参数");
        }
        return modelService.updateThreshold(id, threshold);
    }

    @DeleteMapping("/{id}")
    public ModelInfoDto delete(@PathVariable String id) {
        return modelService.delete(id);
    }
}
