package com.sleepsense.files.dto;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.sleepsense.common.safety.ReportSafety;
import com.sleepsense.files.FileDocument;

public record FileResponse(
        @JsonProperty("_id") String id,
        String path,
        String report,
        List<Integer> predictions,
        String sleepRating,
        Instant createdAt,
        Instant updatedAt) {

    public static FileResponse from(FileDocument document) {
        return new FileResponse(
                document.getId() == null ? null : document.getId().toHexString(),
                document.getStorageKey(),
                ReportSafety.forDisplay(document.getReport()),
                document.getPredictions() == null ? List.of() : document.getPredictions(),
                document.getSleepRating(),
                document.getCreatedAt(),
                document.getUpdatedAt());
    }
}
