package com.sleepsense.analysis.ml;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Subset of the ML {@code /predict} response needed by the backend. The huge
 * {@code samples} array is deliberately not declared: Jackson skips unknown
 * fields without materialising millions of waveform doubles.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MlPredictResponse(
        List<Integer> predictions,
        @JsonProperty("total_trials") Integer totalTrials,
        @JsonProperty("prediction_mode") String predictionMode,
        @JsonProperty("inference_backend") String inferenceBackend,
        Boolean smoothed) {
}
