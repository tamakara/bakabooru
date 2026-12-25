package com.tamakara.bakabooru.module.model.controller;

import com.tamakara.bakabooru.module.model.dto.BootstrapStatusDto;
import com.tamakara.bakabooru.module.model.service.ModelService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/models")
@RequiredArgsConstructor
public class ModelController {

    private final ModelService modelService;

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
