package com.sleepsense.common.config;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.autoconfigure.mongo.MongoClientSettingsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;

/**
 * Keeps MongoDB failure detection fast. The public {@code /health} endpoint is
 * polled by the frontend while a free-tier instance boots, so it must never
 * block for the driver's 30 second default when the database is unreachable.
 */
@Configuration
public class MongoConfig {

    @Bean
    MongoClientSettingsBuilderCustomizer mongoTimeoutCustomizer() {
        return builder -> builder
                .applyToClusterSettings(settings ->
                        settings.serverSelectionTimeout(3, TimeUnit.SECONDS))
                .applyToSocketSettings(settings -> settings
                        .connectTimeout(3, TimeUnit.SECONDS)
                        .readTimeout(10, TimeUnit.SECONDS));
    }

    /**
     * MongoDB stores BSON dates with millisecond precision. Truncating here keeps
     * the immediate create response byte-for-byte closer to the legacy Mongoose
     * contract instead of returning nanosecond precision that is lost on reload.
     */
    @Bean
    DateTimeProvider auditingDateTimeProvider() {
        return () -> Optional.of(Instant.now().truncatedTo(ChronoUnit.MILLIS));
    }
}
