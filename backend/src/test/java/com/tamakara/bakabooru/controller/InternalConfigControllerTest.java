package com.tamakara.bakabooru.controller;

import com.tamakara.bakabooru.module.setting.service.SettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InternalConfigControllerTest {
    private SettingService settings;
    private InternalConfigController controller;

    @BeforeEach
    void setUp() {
        settings = mock(SettingService.class);
        controller = new InternalConfigController(settings);
    }

    @Test
    void batchReturnsUnifiedValuesObject() {
        String key = "inference.concurrency.clip-vit-base-patch32";
        when(settings.getModelConcurrencyValue("clip-vit-base-patch32")).thenReturn("2");
        when(settings.getValue(SettingService.ACTIVE_CLIP, "")).thenReturn("clip-vit-base-patch32");

        assertEquals(Map.of("values", Map.of(
                key, "2",
                SettingService.ACTIVE_CLIP, "clip-vit-base-patch32")),
                controller.getMany(key + ",model.active-clip-id"));
        verify(settings).getModelConcurrencyValue("clip-vit-base-patch32");
        verify(settings).getValue(SettingService.ACTIVE_CLIP, "");
    }

    @Test
    void singleKeyUsesSameResponseShape() {
        String key = "inference.concurrency.clip-vit-base-patch32";
        when(settings.getModelConcurrencyValue("clip-vit-base-patch32")).thenReturn("1");
        assertEquals(Map.of("values", Map.of(key, "1")), controller.get(key));
    }

    @Test
    void rejectsUnknownKeys() {
        assertThrows(ResponseStatusException.class,
                () -> controller.getMany("unknown.setting"));
    }
}
