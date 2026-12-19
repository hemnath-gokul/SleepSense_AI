package com.sleepsense.analysis;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Durable v1 analysis record. A document is created for every legacy
 * {@code files} entry by the idempotent backfill and for every ML-backed ingest.
 *
 * <p>The pair {@code (userId, recordingId)} is unique, which makes the backfill
 * safe to run repeatedly and concurrently.</p>
 */
@Document(collection = "analyses")
@CompoundIndex(name = "user_recording_unique", def = "{'userId': 1, 'recordingId': 1}", unique = true)
@CompoundIndex(name = "user_created_desc", def = "{'userId': 1, 'createdAt': -1}")
public class AnalysisDocument {

    @Id
    private ObjectId id;
    private ObjectId userId;
    private ObjectId recordingId;
    private String fileName;
    private String filePath;
    private String report;
    private List<Integer> predictions = new ArrayList<>();
    private String sleepRating;
    private Double sleepEfficiencyPercent;
    private String modelVersion;
    private String predictionMode;
    private String inferenceBackend;
    private String source;
    private Map<String, Object> metrics = new LinkedHashMap<>();
    private Instant createdAt;
    private Instant updatedAt;

    public ObjectId getId() {
        return id;
    }

    public void setId(ObjectId id) {
        this.id = id;
    }

    public ObjectId getUserId() {
        return userId;
    }

    public void setUserId(ObjectId userId) {
        this.userId = userId;
    }

    public ObjectId getRecordingId() {
        return recordingId;
    }

    public void setRecordingId(ObjectId recordingId) {
        this.recordingId = recordingId;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getFilePath() {
        return filePath;
    }

    public void setFilePath(String filePath) {
        this.filePath = filePath;
    }

    public String getReport() {
        return report;
    }

    public void setReport(String report) {
        this.report = report;
    }

    public List<Integer> getPredictions() {
        return predictions;
    }

    public void setPredictions(List<Integer> predictions) {
        this.predictions = predictions;
    }

    public String getSleepRating() {
        return sleepRating;
    }

    public void setSleepRating(String sleepRating) {
        this.sleepRating = sleepRating;
    }

    public Double getSleepEfficiencyPercent() {
        return sleepEfficiencyPercent;
    }

    public void setSleepEfficiencyPercent(Double sleepEfficiencyPercent) {
        this.sleepEfficiencyPercent = sleepEfficiencyPercent;
    }

    public String getModelVersion() {
        return modelVersion;
    }

    public void setModelVersion(String modelVersion) {
        this.modelVersion = modelVersion;
    }

    public String getPredictionMode() {
        return predictionMode;
    }

    public void setPredictionMode(String predictionMode) {
        this.predictionMode = predictionMode;
    }

    public String getInferenceBackend() {
        return inferenceBackend;
    }

    public void setInferenceBackend(String inferenceBackend) {
        this.inferenceBackend = inferenceBackend;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public Map<String, Object> getMetrics() {
        return metrics;
    }

    public void setMetrics(Map<String, Object> metrics) {
        this.metrics = metrics;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
