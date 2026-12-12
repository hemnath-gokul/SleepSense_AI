package com.sleepsense.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT policy for the additive {@code /api/v1} surface. The signing secret stays
 * in {@code app.security.jwt-secret} so existing configuration keeps working.
 */
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(String issuer, long ttlSeconds, long clockSkewSeconds) {

    public JwtProperties {
        if (issuer == null || issuer.isBlank()) {
            issuer = "sleepsense";
        }
        if (ttlSeconds <= 0) {
            ttlSeconds = 3_600;
        }
        if (clockSkewSeconds < 0) {
            clockSkewSeconds = 30;
        }
    }
}
