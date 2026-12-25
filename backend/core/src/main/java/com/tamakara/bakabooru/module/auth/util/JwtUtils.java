package com.tamakara.bakabooru.module.auth.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.util.Date;

public final class JwtUtils {

    private JwtUtils() {
    }

    public static SecretKey keyFromBytes(byte[] keyBytes) {
        return Keys.hmacShaKeyFor(keyBytes);
    }

    public static String createToken(SecretKey secretKey, long expirationMillis) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .header().add("typ", "JWT").and()
                .issuedAt(new Date(now))
                .expiration(new Date(now + expirationMillis))
                .signWith(secretKey)
                .compact();
    }

    public static boolean isValid(String token, SecretKey secretKey) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return claims.getExpiration() != null && claims.getExpiration().after(new Date());
        } catch (Exception ignored) {
            return false;
        }
    }
}
