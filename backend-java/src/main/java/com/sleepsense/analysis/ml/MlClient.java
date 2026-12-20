package com.sleepsense.analysis.ml;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Typed client for the FastAPI inference service.
 *
 * <p>The service returns waveform {@code samples} alongside predictions. The
 * backend only needs predictions, so pages are fetched with a bounded
 * {@code page_size} and the sample arrays are skipped during deserialisation.
 * This keeps memory flat for multi-hour recordings.</p>
 */
@Component
public class MlClient {

    static final int DEFAULT_PAGE_SIZE = 2_000;
    static final int MAX_PAGES = 10_000;
    public static final String DEFAULT_MODEL_VERSION = "cnn-lstm";
    private static final String RETRY = "ml";

    private final RestClient restClient;
    @org.springframework.beans.factory.annotation.Value("${ML_UPLOAD_INPUT:false}") private boolean uploadInput;

    public MlClient(RestClient mlRestClient) {
        this.restClient = mlRestClient;
    }

    @Retry(name = RETRY)
    @CircuitBreaker(name = RETRY)
    public MlHealthResponse health() {
        return restClient.get()
                .uri("/health")
                .retrieve()
                .body(MlHealthResponse.class);
    }

    @Retry(name = RETRY)
    @CircuitBreaker(name = RETRY)
    public MlPredictionResult predictAllWithMetadata(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            throw new IllegalArgumentException("filePath is required");
        }

        List<Integer> predictions = new ArrayList<>();
        int totalTrials = Integer.MAX_VALUE;
        int page = 1;
        String predictionMode = null;
        String inferenceBackend = null;

        while (page <= MAX_PAGES && predictions.size() < totalTrials) {
            MlPredictResponse response = predictPage(filePath, page, DEFAULT_PAGE_SIZE);
            if (response == null || response.predictions() == null || response.predictions().isEmpty()) {
                break;
            }
            if (predictionMode == null) {
                predictionMode = response.predictionMode();
            }
            if (inferenceBackend == null) {
                inferenceBackend = response.inferenceBackend();
            }
            predictions.addAll(response.predictions());
            if (response.totalTrials() != null) {
                totalTrials = response.totalTrials();
            } else if (response.predictions().size() < DEFAULT_PAGE_SIZE) {
                break;
            }
            page++;
        }

        if (totalTrials != Integer.MAX_VALUE && predictions.size() > totalTrials) {
            predictions = new ArrayList<>(predictions.subList(0, totalTrials));
        }
        return new MlPredictionResult(List.copyOf(predictions), predictionMode, inferenceBackend);
    }

    public List<Integer> predictAll(String filePath) {
        return predictAllWithMetadata(filePath).predictions();
    }

    /**
     * Report generation is not retried automatically: Gemini calls are billed
     * and a retry after an ambiguous timeout could duplicate a generation. The
     * circuit breaker still protects the service from a failing dependency.
     */
    @CircuitBreaker(name = RETRY)
    public MlReportResponse generateReport(List<Integer> predictions) {
        return restClient.post()
                .uri("/generate_sleep_report")
                .body(new ReportRequest(predictions == null ? List.of() : predictions))
                .retrieve()
                .body(MlReportResponse.class);
    }

    private MlPredictResponse predictPage(String filePath, int page, int pageSize) {
        if (uploadInput) return predictUploadPage(filePath, page, pageSize);
        return restClient.post()
                .uri(uriBuilder -> uriBuilder
                        .path("/predict")
                        .queryParam("page", page)
                        .queryParam("page_size", pageSize)
                        .build())
                .body(new PredictRequest(filePath))
                .retrieve()
                .body(MlPredictResponse.class);
    }

    private MLPredictResponse predictUploadPage(String filePath, int page, int pageSize) {
        var body = new org.springframework.http.client.MultipartBodyBuilder();
        body.part("file", new org.springframework.core.io.FileSystemResource(filePath));
        return restClient.post()
            .uri(uriBuilder -> uriBuilder.path("/predict-upload").queryParam("page", page).queryParam("page_size", pageSize).build())
            .contentType(org.springframework.http.MediaType.MULTIPART_FORM_DATA)
            .body(body.build())
            .retrieve()
            .body(MLPredictResponse.class);
    }

    private record PredictRequest(@JsonProperty("file_path") String filePath) {
    }

    private record ReportRequest(List<Integer> predictions) {
    }

    /** Predictions plus the additive metadata used by the analysis document. */
    public record MlPredictionResult(List<Integer> predictions,
                                     String predictionMode,
                                     String inferenceBackend) {
    }
}
