package com.sleepsense.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * ML service coordinates used by the analysis pipeline.
 *
 * <p>{@code internal-token} is sent as {@code X-Internal-Token}; it lets the
 * backend use path-based inference while public browser traffic uses JWTs.
 * {@code require-ready} rejects a degraded or fallback ML service in production.</p>
 */
@ConfigurationProperties(prefix = "app.ml")
public record MlProperties(String baseUrl,
                           int connectTimeoutMs,
                           int readTimeoutMs,
                           String internalToken,
                           boolean requireReady) {

    @ConstructorBinding
    public MlProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://localhost:8000";
        }
        if (connectTimeoutMs <= 0) {
            connectTimeoutMs = 5_000;
        }
        if (readTimeoutMs <= 0) {
            readTimeoutMs = 120_000;
        }
        if (internalToken == null) {
            internalToken = "";
        }
    }

    /** Backwards-compatible constructor for tests and older callers. */
    public MlProperties(String baseUrl, int connectTimeoutMs, int readTimeoutMs) {
        this(baseUrl, connectTimeoutMs, readTimeoutMs, "", false);
    }
}
