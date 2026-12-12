package com.sleepsense.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Controls the idempotent legacy {@code files → analyses} migration. Read-time
 * backfill always runs; this flag only decides whether the whole database is
 * scanned at startup.
 */
@ConfigurationProperties(prefix = "app.analysis")
public record AnalysisProperties(Boolean backfillOnStartup) {

    public AnalysisProperties {
        if (backfillOnStartup == null) {
            backfillOnStartup = Boolean.TRUE;
        }
    }

    public boolean shouldBackfillOnStartup() {
        return Boolean.TRUE.equals(backfillOnStartup);
    }
}
