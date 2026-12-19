package com.sleepsense.common.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Removal of uploads that were never saved as a recording.
 *
 * @param cleanupEnabled off unless explicitly enabled
 * @param expireAfter how long an upload may wait to be saved
 */
@ConfigurationProperties(prefix = "app.unsaved-uploads")
public record UnsavedUploadProperties(boolean cleanupEnabled, Duration expireAfter) {

    /** Anything shorter could remove an upload while it is still being analysed. */
    static final Duration MINIMUM = Duration.ofHours(1);

    public UnsavedUploadProperties {
        if (expireAfter == null) {
            expireAfter = Duration.ofHours(24);
        }
        if (expireAfter.compareTo(MINIMUM) < 0) {
            throw new IllegalArgumentException("app.unsaved-uploads.expire-after must be at least 1 hour");
        }
    }
}
