package com.sleepsense.files;

import com.sleepsense.common.config.UnsavedUploadProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Removes expired unsaved uploads in the background. Off unless explicitly enabled. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.unsaved-uploads.cleanup-enabled", havingValue = "true")
public class UnsavedUploadCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(UnsavedUploadCleanupJob.class);

    private final RecordingDeletionService deletions;
    private final UnsavedUploadProperties properties;

    public UnsavedUploadCleanupJob(RecordingDeletionService deletions, UnsavedUploadProperties properties) {
        this.deletions = deletions;
        this.properties = properties;
    }

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT10M")
    public void run() {
        try {
            deletions.removeExpiredUploads(properties.expireAfter());
        } catch (RuntimeException error) {
            log.warn("Skipped unsaved upload cleanup: {}", error.getClass().getSimpleName());
        }
    }
}
