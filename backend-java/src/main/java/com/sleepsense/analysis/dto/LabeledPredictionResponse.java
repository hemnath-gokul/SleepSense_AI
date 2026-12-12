package com.sleepsense.analysis.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Matches the ML service's {@code labeled_preds} objects so the same component
 * can render either source without a translation layer.
 */
public record LabeledPredictionResponse(
        @JsonProperty("Label") String label,
        String currentValue) {
}
