package com.sleepsense.common.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class ProductionConfigValidatorTest {

    @Test
    void rejectsWildcardOriginAndEphemeralSecret() {
        AppProperties insecure = new AppProperties(
                new AppProperties.Cors("*"),
                new AppProperties.Uploads("uploads", 64, List.of(".sseeg", ".npy", ".edf", ".pt"), true),
                new AppProperties.Security("", false, false, true),
                new AppProperties.RateLimit(10, 1, 20));
        MlProperties ml = new MlProperties("http://ml:8000", 1000, 1000, "", true);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new ProductionConfigValidator(insecure, ml).afterPropertiesSet());

        assertTrue(error.getMessage().contains("JWT_SECRET"));
        assertTrue(error.getMessage().contains("ALLOWED_ORIGINS"));
    }

    @Test
    void acceptsHardenedConfiguration() {
        AppProperties secure = new AppProperties(
                new AppProperties.Cors("https://sleepsense.example"),
                new AppProperties.Uploads("uploads", 64, List.of(".sseeg", ".npy", ".edf"), false),
                new AppProperties.Security("a".repeat(64), false, true, true),
                new AppProperties.RateLimit(10, 1, 20, true));
        MlProperties ml = new MlProperties("http://ml:8000", 1000, 1000, "internal-secret", true);

        assertDoesNotThrow(() -> new ProductionConfigValidator(secure, ml).afterPropertiesSet());
    }
}
