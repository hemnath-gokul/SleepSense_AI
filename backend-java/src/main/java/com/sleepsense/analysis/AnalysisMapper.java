package com.sleepsense.analysis;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.sleepsense.analysis.dto.AnalysisDetailResponse;
import com.sleepsense.analysis.dto.AnalysisSummaryResponse;
import com.sleepsense.analysis.dto.LabeledPredictionResponse;
import com.sleepsense.common.safety.ReportSafety;
import com.sleepsense.files.FileDocument;
import org.bson.types.ObjectId;
import org.springframework.stereotype.Component;

/**
 * Maps legacy recordings and ML ingests into the v1 representation. All metrics
 * are recomputed from the stored prediction list, never trusted from a client.
 */
@Component
public class AnalysisMapper {

    public static final String SOURCE_LEGACY = "legacy-backfill";
    public static final String SOURCE_ML = "ml";

    public AnalysisDocument fromFile(ObjectId userId, FileDocument file, String source, String modelVersion) {
        return fromFile(userId, file, source, modelVersion, null, null);
    }

    public AnalysisDocument fromFile(ObjectId userId,
                                     FileDocument file,
                                     String source,
                                     String modelVersion,
                                     String predictionMode,
                                     String inferenceBackend) {
        List<Integer> predictions = file.getPredictions() == null
                ? List.of()
                : new ArrayList<>(file.getPredictions());
        Map<String, Object> metrics = SleepMetricsCalculator.compute(predictions);

        Instant createdAt = file.getCreatedAt() != null
                ? file.getCreatedAt()
                : Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant updatedAt = file.getUpdatedAt() != null ? file.getUpdatedAt() : createdAt;

        AnalysisDocument document = new AnalysisDocument();
        document.setUserId(userId);
        document.setRecordingId(file.getId());
        document.setFileName(fileNameOf(file.getPath()));
        document.setFilePath(file.getPath());
        document.setReport(file.getReport());
        document.setPredictions(predictions);
        document.setSleepRating(file.getSleepRating());
        document.setSleepEfficiencyPercent(asDouble(metrics.get("sleepEfficiencyPercent")));
        document.setModelVersion(modelVersion);
        document.setPredictionMode(predictionMode);
        document.setInferenceBackend(inferenceBackend);
        document.setSource(source);
        document.setMetrics(metrics);
        document.setCreatedAt(createdAt);
        document.setUpdatedAt(updatedAt);
        return document;
    }

    public AnalysisSummaryResponse toSummary(AnalysisDocument document) {
        List<Integer> predictions = safePredictions(document);
        return new AnalysisSummaryResponse(
                hex(document.getId()),
                hex(document.getRecordingId()),
                document.getFileName(),
                fileNameOf(document.getFilePath()),
                predictions.size(),
                (long) predictions.size() * SleepMetricsCalculator.MODEL_EPOCH_SECONDS,
                document.getSleepRating(),
                document.getSleepEfficiencyPercent(),
                SleepMetricsCalculator.labelFrequency(predictions),
                document.getModelVersion(),
                document.getSource(),
                document.getReport() != null && !document.getReport().isBlank(),
                document.getCreatedAt(),
                document.getUpdatedAt());
    }

    public AnalysisDetailResponse toDetail(AnalysisDocument document) {
        List<Integer> predictions = safePredictions(document);
        List<LabeledPredictionResponse> labeled = predictions.stream()
                .map(stage -> new LabeledPredictionResponse(SleepMetricsCalculator.labelFor(stage)))
                .toList();
        Map<String, Object> metrics = document.getMetrics() == null
                ? SleepMetricsCalculator.compute(predictions)
                : document.getMetrics();

        return new AnalysisDetailResponse(
                hex(document.getId()),
                hex(document.getRecordingId()),
                document.getFileName(),
                fileNameOf(document.getFilePath()),
                ReportSafety.forDisplay(document.getReport()),
                predictions,
                labeled,
                SleepMetricsCalculator.labelFrequency(predictions),
                predictions.size(),
                (long) predictions.size() * SleepMetricsCalculator.MODEL_EPOCH_SECONDS,
                document.getSleepRating(),
                document.getSleepEfficiencyPercent(),
                document.getModelVersion(),
                document.getPredictionMode(),
                document.getInferenceBackend(),
                document.getSource(),
                metrics,
                document.getCreatedAt(),
                document.getUpdatedAt());
    }

    private static List<Integer> safePredictions(AnalysisDocument document) {
        return document.getPredictions() == null ? List.of() : document.getPredictions();
    }

    private static String hex(ObjectId id) {
        return id == null ? null : id.toHexString();
    }

    private static Double asDouble(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        return null;
    }

    static String fileNameOf(String path) {
        if (path == null || path.isBlank()) {
            return "recording";
        }
        String normalized = path.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        String name = slash < 0 ? normalized : normalized.substring(slash + 1);
        return name.isBlank() ? "recording" : name;
    }
}
