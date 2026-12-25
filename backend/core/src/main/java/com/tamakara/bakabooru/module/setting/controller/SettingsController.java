package com.tamakara.bakabooru.module.setting.controller;

import com.tamakara.bakabooru.module.setting.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/settings")
@RequiredArgsConstructor
public class SettingsController {

    private final SettingService settingService;

    @GetMapping
    public Map<String, String> getSettings() {
        return settingService.getEditableSettings();
    }

    @PutMapping
    public Map<String, String> updateSettings(@RequestBody Map<String, String> body) {
        return settingService.updateEditableSettings(body);
    }
}
