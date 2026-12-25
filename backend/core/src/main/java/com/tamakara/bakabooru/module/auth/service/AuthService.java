package com.tamakara.bakabooru.module.auth.service;

import com.tamakara.bakabooru.module.auth.util.JwtUtils;
import com.tamakara.bakabooru.module.setting.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final long TOKEN_TTL_MS = 7L * 24 * 60 * 60 * 1000; // 7 days for personal convenience
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final SettingService settingService;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public boolean isInitialized() {
        return "true".equalsIgnoreCase(settingService.getValue(SettingService.AUTH_INITIALIZED, "false"));
    }

    public boolean isPasswordSet() {
        return StringUtils.hasText(settingService.getValue(SettingService.AUTH_PASSWORD_HASH, ""));
    }

    public String login(String password) {
        String storedHash = settingService.getValue(SettingService.AUTH_PASSWORD_HASH, "");
        if (!StringUtils.hasText(storedHash)) {
            return JwtUtils.createToken(jwtSecretKey(), TOKEN_TTL_MS);
        }
        if (password == null || !passwordEncoder.matches(password, storedHash)) {
            throw new SecurityException("密码错误");
        }
        return JwtUtils.createToken(jwtSecretKey(), TOKEN_TTL_MS);
    }

    public void setupOrUpdatePassword(String password) {
        String raw = password == null ? "" : password.trim();
        String hash = raw.isEmpty() ? "" : passwordEncoder.encode(raw);
        ensureSecretBytes();
        settingService.upsert(SettingService.AUTH_PASSWORD_HASH, hash);
        settingService.upsert(SettingService.AUTH_INITIALIZED, "true");
    }

    public boolean isValidToken(String token) {
        if (!isInitialized() || !isPasswordSet()) {
            return true;
        }
        return JwtUtils.isValid(token, jwtSecretKey());
    }

    /** Generates a URL-safe HMAC signature for private local media URLs. */
    public String signMedia(String variant, String hash, long expiresAtEpochSec) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(ensureSecretBytes(), "HmacSHA256"));
            String payload = variant + ":" + hash + ":" + expiresAtEpochSec;
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception ex) {
            throw new RuntimeException("生成媒体签名失败", ex);
        }
    }

    public boolean verifyMediaSignature(String variant, String hash, long expiresAtEpochSec, String signature) {
        if (!isInitialized() || !isPasswordSet()) {
            return true;
        }
        if (!StringUtils.hasText(signature) || expiresAtEpochSec < Instant.now().getEpochSecond()) {
            return false;
        }
        String expected = signMedia(variant, hash, expiresAtEpochSec);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8)
        );
    }

    private SecretKey jwtSecretKey() {
        return JwtUtils.keyFromBytes(ensureSecretBytes());
    }

    private synchronized byte[] ensureSecretBytes() {
        String encoded = settingService.getValue(SettingService.AUTH_JWT_SECRET, "");
        if (StringUtils.hasText(encoded)) {
            try {
                byte[] decoded = Base64.getDecoder().decode(encoded);
                if (decoded.length >= 32) {
                    return decoded;
                }
            } catch (IllegalArgumentException ignored) {
                // Regenerate below if corrupted
            }
        }
        byte[] fresh = new byte[32];
        SECURE_RANDOM.nextBytes(fresh);
        settingService.upsert(SettingService.AUTH_JWT_SECRET, Base64.getEncoder().encodeToString(fresh));
        return fresh;
    }
}
