package com.sleepsense.analysis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Optional startup scan. It is best-effort: a cold or unavailable MongoDB must
 * not stop the service from booting, because {@code /health} is what the
 * frontend uses to surface the wake-up state.
 */
@Component
@ConditionalOnProperty(name = "app.analysis.backfill-on-startup", havingValue = "true", matchIfMissing = true)
public class AnalysisBackfillRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AnalysisBackfillRunner.class);

    private final AnalysisBackfillService backfillService;

    public AnalysisBackfillRunner(AnalysisBackfillService backfillService) {
        this.backfillService = backfillService;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            backfillService.backfillAll();
        } catch (RuntimeException error) {
            log.warn("Skipped startup analysis backfill: {}", error.getMessage());
        }
    }
}
