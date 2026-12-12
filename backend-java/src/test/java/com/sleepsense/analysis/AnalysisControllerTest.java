package com.sleepsense.analysis;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.sleepsense.analysis.dto.AnalysisDetailResponse;
import com.sleepsense.analysis.dto.AnalysisSummaryResponse;
import com.sleepsense.analysis.dto.LabeledPredictionResponse;
import com.sleepsense.analysis.dto.PageResponse;
import com.sleepsense.common.error.ApiException;
import com.sleepsense.common.error.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;

class AnalysisControllerTest {

    private static final String USER_ID = "507f1f77bcf86cd799439011";
    private static final String ANALYSIS_ID = "507f1f77bcf86cd799439099";

    private AnalysisService analysisService;
    private AnalysisIngestService ingestService;
    private MockMvc mockMvc;
    private Principal principal;

    @BeforeEach
    void setUp() {
        analysisService = mock(AnalysisService.class);
        ingestService = mock(AnalysisIngestService.class);
        principal = new UsernamePasswordAuthenticationToken(USER_ID, null, List.of());
        mockMvc = MockMvcBuilders.standaloneSetup(new AnalysisController(analysisService, ingestService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void listReturnsStablePageEnvelope() throws Exception {
        when(analysisService.list(USER_ID, 0, 20)).thenReturn(
                new PageResponse<>(List.of(summary()), 0, 20, 1, 1, true, true));

        mockMvc.perform(get("/api/v1/analyses").principal(principal))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(ANALYSIS_ID))
                .andExpect(jsonPath("$.content[0].fileName").value("night.pt"))
                .andExpect(jsonPath("$.content[0].totalEpochs").value(4))
                .andExpect(jsonPath("$.content[0].labelFrequency.Wake").value(0.05))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.first").value(true))
                .andExpect(jsonPath("$.last").value(true));
    }

    @Test
    void listForwardsPagingParameters() throws Exception {
        when(analysisService.list(USER_ID, 2, 5)).thenReturn(
                new PageResponse<>(List.of(), 2, 5, 0, 0, false, true));

        mockMvc.perform(get("/api/v1/analyses")
                        .param("page", "2")
                        .param("size", "5")
                        .principal(principal))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(5));
    }

    @Test
    void invalidPagingReturns400() throws Exception {
        when(analysisService.list(USER_ID, -1, 20))
                .thenThrow(new ApiException(HttpStatus.BAD_REQUEST, "page must be >= 0"));

        mockMvc.perform(get("/api/v1/analyses").param("page", "-1").principal(principal))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("page must be >= 0"));
    }

    @Test
    void detailReturnsPredictionsLabelsAndMetrics() throws Exception {
        when(analysisService.get(USER_ID, ANALYSIS_ID)).thenReturn(detail());

        mockMvc.perform(get("/api/v1/analyses/" + ANALYSIS_ID).principal(principal))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ANALYSIS_ID))
                .andExpect(jsonPath("$.predictions.length()").value(4))
                .andExpect(jsonPath("$.labeledPredictions[0].Label").value("Wake"))
                .andExpect(jsonPath("$.labeledPredictions[1].Label").value("N2"))
                .andExpect(jsonPath("$.metrics.totalDurationSeconds").value(12))
                .andExpect(jsonPath("$.report").value("Report"));
    }

    @Test
    void unknownAnalysisReturns404() throws Exception {
        when(analysisService.get(USER_ID, ANALYSIS_ID))
                .thenThrow(new ApiException(HttpStatus.NOT_FOUND, "Analysis not found"));

        mockMvc.perform(get("/api/v1/analyses/" + ANALYSIS_ID).principal(principal))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Analysis not found"));
    }

    @Test
    void ingestReturns201WithDetail() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "night.pt", "application/octet-stream", new byte[]{1, 2, 3});
        when(ingestService.ingest(eq(USER_ID), any(MultipartFile.class), eq(false)))
                .thenReturn(detail());

        mockMvc.perform(multipart("/api/v1/analyses").file(file).principal(principal))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ANALYSIS_ID))
                .andExpect(jsonPath("$.predictions.length()").value(4));
    }

    @Test
    void ingestWithoutFileReturnsLegacyMultipartMessage() throws Exception {
        mockMvc.perform(multipart("/api/v1/analyses").principal(principal))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("No file uploaded"));
    }

    private static AnalysisSummaryResponse summary() {
        return new AnalysisSummaryResponse(
                ANALYSIS_ID,
                "507f1f77bcf86cd799439012",
                "night.pt",
                "/app/uploads/night.pt",
                4,
                12L,
                "7.5",
                75.0,
                Map.of("Wake", 0.05, "N2", 0.15),
                "legacy",
                AnalysisMapper.SOURCE_LEGACY,
                true,
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-01T00:05:00Z"));
    }

    private static AnalysisDetailResponse detail() {
        return new AnalysisDetailResponse(
                ANALYSIS_ID,
                "507f1f77bcf86cd799439012",
                "night.pt",
                "/app/uploads/night.pt",
                "Report",
                List.of(0, 2, 2, 3),
                List.of(
                        new LabeledPredictionResponse("Wake", "1-2"),
                        new LabeledPredictionResponse("N2", "1-1.5"),
                        new LabeledPredictionResponse("N2", "1-1.5"),
                        new LabeledPredictionResponse("N3", "0.75-1.5")),
                Map.of("Wake", 0.05, "N2", 0.15),
                4,
                12L,
                "7.5",
                75.0,
                "legacy",
                AnalysisMapper.SOURCE_LEGACY,
                Map.of("totalDurationSeconds", 12L, "sleepEfficiencyPercent", 75.0),
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-01T00:05:00Z"));
    }
}
