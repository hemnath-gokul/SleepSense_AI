package com.sleepsense.common.config;

import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Fails the production profile fast on insecure configuration.
 *
 * <p>This deliberately runs before request handling so a deployment with a
 * wildcard origin, an ephemeral JWT key, an orphaned ML service, or a public
 * pickle upload cannot start silently. Message text never includes secrets.</p>
 */
@Component
@Profile("prod")
public class ProductionConfigValidator implements InitializingBean {

    private final AppProperties properties;
    private final MlProperties mlProperties;

    public ProductionConfigValidator(AppProperties properties, MlProperties mlProperties) {
        this.properties = properties;
        this.mlProperties = mlProperties;
    }

    @Override
    public void afterPropertiesSet() {
        List<String> problems = new java.util.ArrayList<>();

        String secret = properties.security().jwtSecret();
        if (secret == null || secret.isBlank()) {
            problems.add("JWT_SECRET must be set");
        } else if (secret.length() < 32) {
            problems.add("JWT_SECRET must be at least 32 characters");
        }

        String origins = properties.cors().allowedOrigins();
        if (origins == null || origins.isBlank() || "*".equals(origins.trim())) {
            problems.add("ALLOWED_ORIGINS must be an explicit allowlist");
        }

        if (mlProperties.internalToken() == null || mlProperties.internalToken().isBlank()) {
            problems.add("ML_INTERNAL_TOKEN must be set");
        }

        if (!properties.security().legacyAuthRequired()) {
            problems.add("LEGACY_AUTH_REQUIRED must be true");
        }

        if (properties.uploads().allowedExtensions().stream()
                .anyMatch(extension -> ".pt".equals(extension.toLowerCase(Locale.ROOT)))) {
            problems.add("UPLOAD_ALLOWED_EXTENSIONS must not include .pt");
        }

        if (!problems.isEmpty()) {
            throw new IllegalStateException(
                    "Insecure production configuration: " + String.join("; ", problems));
        }
    }
}
