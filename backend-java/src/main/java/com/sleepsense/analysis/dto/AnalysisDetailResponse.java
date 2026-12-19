package com.sleepsense.analysis.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record AnalysisDetailResponse(
        String id,
        String recordingId,
        String fileName,
        String filePath,
        String report,
        List<Integer> predictions,
        List<LabeledPredictionResponse> labeledPredictions,
        Map<String, Double> labelFrequency,
        int totalEpochs,
        long durationSeconds,
        String sleepRating,
        Double sleepEfficiencyPercent,
        String modelVersion,
        String predictionMode,
        String inferenceBackend,
        String source,
        Map<String, Object> metrics,
        Instant createdAt,
        Instant updatedAt) {

    /** Backwards-compatible constructor for existing callers and tests. */
    public AnalysisDetailResponse(String id,
                                  String recordingId,
                                  String fileName,
                                  String filePath,
                                  String report,
                                  List<Integer> predictions,
                                  List<LabeledPredictionResponse> labeledPredictions,
                                  Map<String, Double> labelFrequency,
                                  int totalEpochs,
                                  long durationSeconds,
                                  String sleepRating,
                                  Double sleepEfficiencyPercent,
                                  String modelVersion,
                                  String source,
                                  Map<String, Object> metrics,
                                  Instant createdAt,
                                  Instant updatedAt) {
        this(id, recordingId, fileName, filePath, report, predictions, labeledPredictions,
                labelFrequency, totalEpochs, durationSeconds, sleepRating,
                sleepEfficiencyPercent, modelVersion, null, null, source, metrics,
                createdAt, updatedAt);
    }
}
