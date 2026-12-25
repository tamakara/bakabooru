package com.tamakara.bakabooru.module.auth.controller;

import com.tamakara.bakabooru.module.auth.service.AuthService;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final SettingService settingService;

    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of(
                "initialized", authService.isInitialized(),
                "passwordSet", authService.isPasswordSet(),
                "siteTitle", settingService.getSiteTitle()
        );
    }

    @PostMapping("/setup")
    public Map<String, String> setup(@RequestBody Map<String, String> body) {
        if (authService.isInitialized()) {
            throw new IllegalStateException("系统已完成初始化");
        }
        String password = body == null ? "" : body.getOrDefault("password", "");
        authService.setupOrUpdatePassword(password);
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
