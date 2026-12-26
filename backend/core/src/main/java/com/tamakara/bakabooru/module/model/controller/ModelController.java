package com.tamakara.bakabooru.module.model.controller;

import com.tamakara.bakabooru.module.model.dto.BootstrapStatusDto;
import com.tamakara.bakabooru.module.model.dto.ModelOverviewDto;
import com.tamakara.bakabooru.module.model.dto.ModelOverviewDto.ModelCardDto;
import com.tamakara.bakabooru.module.model.service.ModelService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/models")
@RequiredArgsConstructor
public class ModelController {

    private final ModelService modelService;

    @GetMapping
    public ModelOverviewDto overview() {
        return modelService.getOverview();
    }

    @PostMapping("/{id}/download")
    public ModelCardDto download(@PathVariable String id) {
        return modelService.download(id);
    }

    @PostMapping("/{id}/enable")
    public ModelCardDto enable(@PathVariable String id) {
        return modelService.enable(id);
    }

    @PostMapping("/{id}/disable")
    public ModelCardDto disable(@PathVariable String id) {
        return modelService.disable(id);
    }

    @DeleteMapping("/{id}")
    public ModelCardDto delete(@PathVariable String id) {
        return modelService.delete(id);
    }

    @GetMapping("/bootstrap")
    public BootstrapStatusDto bootstrapStatus() {
        return modelService.getBootstrapStatus();
    }

    @PostMapping("/bootstrap/retry")
    public BootstrapStatusDto retryBootstrap(@RequestBody(required = false) Map<String, String> body) {
        String hfToken = body != null ? body.get("hfToken") : null;
        return modelService.retryBootstrap(hfToken);
    }
}
