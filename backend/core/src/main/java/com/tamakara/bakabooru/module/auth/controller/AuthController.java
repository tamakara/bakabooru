package com.tamakara.bakabooru.module.auth.controller;

import com.tamakara.bakabooru.module.auth.service.AuthService;
import com.tamakara.bakabooru.module.model.service.ModelService;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final SettingService settingService;
    private final ModelService modelService;

    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of(
                "initialized", authService.isInitialized(),
                "passwordSet", authService.isPasswordSet(),
                "siteTitle", settingService.getSiteTitle(),
                "systemReady", modelService.isSystemReady()
        );
    }

    @PostMapping("/setup")
    public Map<String, String> setup(@RequestBody Map<String, String> body) {
        if (authService.isInitialized()) {
            throw new IllegalStateException("系统已完成初始化");
        }
        String password = body == null ? "" : body.getOrDefault("password", "");
        String hfToken = body == null ? "" : body.getOrDefault("hfToken", "").trim();
        if (!StringUtils.hasText(hfToken)) {
            throw new IllegalArgumentException("请填写 Hugging Face Token（只读）以用于下载内置模型");
        }
        if (hfToken.length() > 256 || hfToken.contains(" ")) {
            throw new IllegalArgumentException("Hugging Face Token 格式无效");
        }

        settingService.upsert(SettingService.HF_TOKEN, hfToken);
        settingService.upsert(SettingService.ACTIVE_EMBEDDING_ID, ModelService.DEFAULT_EMBEDDING_ID);
        settingService.upsert(SettingService.ACTIVE_TAGGER_ID, ModelService.DEFAULT_TAGGER_ID);
        authService.setupOrUpdatePassword(password);

        modelService.triggerBootstrap();
        return Map.of("token", authService.login(password));
    }

    @PostMapping("/login")
    public Map<String, String> login(@RequestBody Map<String, String> body) {
        String password = body == null ? "" : body.getOrDefault("password", "");
        return Map.of("token", authService.login(password));
    }

    @PostMapping("/password")
    public Map<String, Object> updatePassword(@RequestBody Map<String, String> body) {
        String password = body == null ? "" : body.getOrDefault("password", "");
        authService.setupOrUpdatePassword(password);
        return Map.of("updated", true);
    }
}
