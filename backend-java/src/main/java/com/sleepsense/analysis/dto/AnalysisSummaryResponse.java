package com.sleepsense.analysis.dto;

import java.time.Instant;
import java.util.Map;

/**
 * List projection. Prediction arrays are intentionally excluded so a history
 * page stays small even for overnight recordings with thousands of epochs.
 */
public record AnalysisSummaryResponse(
        String id,
        String recordingId,
        String fileName,
        String filePath,
        int totalEpochs,
        long durationSeconds,
        String sleepRating,
        Double sleepEfficiencyPercent,
        Map<String, Double> labelFrequency,
        String modelVersion,
        String source,
        boolean hasReport,
        Instant createdAt,
        Instant updatedAt) {
}
