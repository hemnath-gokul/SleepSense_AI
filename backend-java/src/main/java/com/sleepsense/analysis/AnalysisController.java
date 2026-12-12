package com.sleepsense.analysis;

import java.security.Principal;

import com.sleepsense.analysis.dto.AnalysisDetailResponse;
import com.sleepsense.analysis.dto.AnalysisSummaryResponse;
import com.sleepsense.analysis.dto.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * JWT-protected analysis history. Every query is scoped to the subject of the
 * bearer token; there is no user id in the path or query string.
 */
@RestController
@RequestMapping("/api/v1/analyses")
@PreAuthorize("isAuthenticated()")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Analyses", description = "Owner-scoped sleep analysis history")
public class AnalysisController {

    private final AnalysisService analysisService;
    private final AnalysisIngestService ingestService;

    public AnalysisController(AnalysisService analysisService, AnalysisIngestService ingestService) {
        this.analysisService = analysisService;
        this.ingestService = ingestService;
    }

    @GetMapping
    @Operation(summary = "List the caller's analyses, newest first")
    public PageResponse<AnalysisSummaryResponse> list(
            Principal principal,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return analysisService.list(principal.getName(), page, size);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Fetch one analysis, including predictions and metrics")
    public AnalysisDetailResponse get(Principal principal, @PathVariable String id) {
        return analysisService.get(principal.getName(), id);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Upload a recording, run inference, and persist the analysis")
    public AnalysisDetailResponse ingest(
            Principal principal,
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "false") boolean generateReport) {
        return ingestService.ingest(principal.getName(), file, generateReport);
    }
}
