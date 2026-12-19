package com.sleepsense.common.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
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
    @EnableConfigurationProperties({AppProperties.class, MlProperties.class, UnsavedUploadProperties.class})
    static class Config {
    }

    @Test
    void unsavedUploadCleanupIsOffAndWaitsADayByDefault() {
        new ApplicationContextRunner().withUserConfiguration(Config.class).run(context -> {
            UnsavedUploadProperties uploads = context.getBean(UnsavedUploadProperties.class);
            assertFalse(uploads.cleanupEnabled());
            assertEquals(Duration.ofHours(24), uploads.expireAfter());
        });
    }

    @Test
    void unsavedUploadExpiryIsConfigurableButNeverTooShort() {
        var runner = new ApplicationContextRunner().withUserConfiguration(Config.class);
        runner.withPropertyValues("app.unsaved-uploads.expire-after=48h").run(context ->
                assertEquals(Duration.ofHours(48), context.getBean(UnsavedUploadProperties.class).expireAfter()));
        for (String unsafe : List.of("59m", "0s", "-24h")) {
            runner.withPropertyValues("app.unsaved-uploads.expire-after=" + unsafe)
                    .run(context -> assertNotNull(context.getStartupFailure(), unsafe));
        }
    }

    @Test
    void bindsEveryNestedBlock() {
        new ApplicationContextRunner()
                .withUserConfiguration(Config.class)
                .withPropertyValues(
                        "app.uploads.dir=data",
                        "app.uploads.allowed-extensions=.npy,.edf",
                        "app.security.jwt-secret=from-config",
                        "app.rate-limit.auth-capacity=7",
                        "app.rate-limit.trust-proxy=true",
                        "app.ml.base-url=http://ml:8000",
                        "app.ml.internal-token=service",
                        "app.ml.require-ready=true")
                .run(context -> {
                    AppProperties app = context.getBean(AppProperties.class);
                    assertEquals("data", app.uploads().dir());
                    assertEquals(List.of(".npy", ".edf"), app.uploads().allowedExtensions());
                    assertEquals("from-config", app.security().jwtSecret());
                    assertEquals(7, app.rateLimit().authCapacity());
                    assertTrue(app.rateLimit().trustProxy());

                    MlProperties ml = context.getBean(MlProperties.class);
                    assertEquals("http://ml:8000", ml.baseUrl());
                    assertEquals("service", ml.internalToken());
                    assertTrue(ml.requireReady());
                });
    }
}
