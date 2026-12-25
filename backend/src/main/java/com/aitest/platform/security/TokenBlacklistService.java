package com.aitest.platform.security;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 轻量级 Token 吊销名单（内存实现）。
 * 适用于单实例部署；多实例场景请替换为 Redis 实现。
 */
@Component
public class TokenBlacklistService {

    private static final int CLEANUP_THRESHOLD = 2048;

    private final Map<String, Long> revokedUntil = new ConcurrentHashMap<>();

    public void revoke(String jti, Instant expiresAt) {
        if (jti == null || expiresAt == null) {
            return;
        }
        if (revokedUntil.size() >= CLEANUP_THRESHOLD) {
            cleanup();
        }
        revokedUntil.put(jti, expiresAt.toEpochMilli());
    }

    public boolean isRevoked(String jti) {
        if (jti == null) {
            return false;
        }
        Long until = revokedUntil.get(jti);
        if (until == null) {
            return false;
        }
        if (until < System.currentTimeMillis()) {
            revokedUntil.remove(jti);
            return false;
        }
        return true;
    }

    private void cleanup() {
        long now = System.currentTimeMillis();
        revokedUntil.entrySet().removeIf(entry -> entry.getValue() < now);
    }
}
