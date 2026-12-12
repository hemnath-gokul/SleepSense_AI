package com.sleepsense.common.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * Binds the records the way Spring Boot does at startup. Records with extra
 * convenience constructors need an explicit {@code @ConstructorBinding};
 * without it the application fails to start or ignores the nested settings.
 */
class PropertiesBindingTest {

    @Configuration
    @EnableConfigurationProperties({AppProperties.class, MlProperties.class})
    static class Config {
    }

    @Test
    void bindsEveryNestedBlock() {
        new ApplicationContextRunner()
                .withUserConfiguration(Config.class)
                .withPropertyValues(
                        "app.uploads.dir=data",
                        "app.uploads.allowed-extensions=.npy,.edf",
                        "app.uploads.public-read=false",
                        "app.security.jwt-secret=from-config",
                        "app.security.legacy-auth-required=true",
                        "app.rate-limit.auth-capacity=7",
                        "app.rate-limit.trust-proxy=true",
                        "app.ml.base-url=http://ml:8000",
                        "app.ml.internal-token=service",
                        "app.ml.require-ready=true")
                .run(context -> {
                    AppProperties app = context.getBean(AppProperties.class);
                    assertEquals("data", app.uploads().dir());
                    assertEquals(List.of(".npy", ".edf"), app.uploads().allowedExtensions());
                    assertFalse(app.uploads().publicRead());
                    assertEquals("from-config", app.security().jwtSecret());
                    assertTrue(app.security().legacyAuthRequired());
                    assertEquals(7, app.rateLimit().authCapacity());
                    assertTrue(app.rateLimit().trustProxy());

                    MlProperties ml = context.getBean(MlProperties.class);
                    assertEquals("http://ml:8000", ml.baseUrl());
                    assertEquals("service", ml.internalToken());
                    assertTrue(ml.requireReady());
                });
    }
}
