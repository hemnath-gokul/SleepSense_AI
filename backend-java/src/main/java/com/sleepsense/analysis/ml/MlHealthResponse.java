package com.sleepsense.analysis.ml;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record MlHealthResponse(
        String status,
        @JsonProperty("model_version") String modelVersion,
        Boolean degraded,
        Boolean ready,
        String backend,
        @JsonProperty("prediction_mode") String predictionMode) {
}
