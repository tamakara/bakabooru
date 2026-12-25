package com.tamakara.bakabooru.module.auth.service;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.tamakara.bakabooru.module.setting.entity.Setting;
import com.tamakara.bakabooru.module.setting.repository.SettingRepository;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private AuthService authService;
    private Map<String, Setting> store;

    @BeforeEach
    void setUp() {
        store = new HashMap<>();
        SettingRepository repo = mock(SettingRepository.class);
        when(repo.findById(anyString())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.getArgument(0))));
        when(repo.save(any(Setting.class))).thenAnswer(inv -> {
            Setting s = inv.getArgument(0);
            store.put(s.getKey(), s);
            return s;
        });
        SettingService settingService = new SettingService(repo, Caffeine.newBuilder().build());
        authService = new AuthService(settingService);
    }

    @Test
    void bcryptPasswordAndJwtValidationWork() {
        authService.setupOrUpdatePassword("secret123");
        assertThat(authService.isInitialized()).isTrue();
        assertThat(authService.isPasswordSet()).isTrue();
        assertThat(store.get(SettingService.AUTH_PASSWORD_HASH).getValue()).startsWith("$2");

        String token = authService.login("secret123");
        assertThat(authService.isValidToken(token)).isTrue();
        assertThat(authService.isValidToken("bad.token")).isFalse();
        assertThatThrownBy(() -> authService.login("wrong")).isInstanceOf(SecurityException.class);
    }

    @Test
    void mediaHmacSignatureVerifiesAndRejectsExpired() {
        authService.setupOrUpdatePassword("secret123");
        long future = Instant.now().getEpochSecond() + 3600;
        String sig = authService.signMedia("thumbnail", "abcdef0123456789", future);
        assertThat(authService.verifyMediaSignature("thumbnail", "abcdef0123456789", future, sig)).isTrue();
        assertThat(authService.verifyMediaSignature("original", "abcdef0123456789", future, sig)).isFalse();
        assertThat(authService.verifyMediaSignature("thumbnail", "abcdef0123456789", 100L, sig)).isFalse();
    }
}
