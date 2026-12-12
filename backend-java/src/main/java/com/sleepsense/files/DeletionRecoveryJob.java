package com.sleepsense.files;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Finishes interrupted deletions in the background. Off unless explicitly enabled. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.deletion.recovery-enabled", havingValue = "true")
public class DeletionRecoveryJob {

    private static final Logger log = LoggerFactory.getLogger(DeletionRecoveryJob.class);

    private final RecordingDeletionService deletions;

    public DeletionRecoveryJob(RecordingDeletionService deletions) {
        this.deletions = deletions;
    }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT10M")
    public void run() {
        try {
            int completed = deletions.recoverInterrupted();
            if (completed > 0) {
                log.info("Completed {} interrupted deletion(s)", completed);
            }
        } catch (RuntimeException error) {
            log.warn("Skipped deletion recovery: {}", error.getClass().getSimpleName());
        }
    }
}
