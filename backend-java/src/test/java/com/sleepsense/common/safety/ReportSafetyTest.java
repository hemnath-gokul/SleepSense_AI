package com.sleepsense.common.safety;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sleepsense.analysis.AnalysisDocument;
import com.sleepsense.analysis.AnalysisMapper;
import com.sleepsense.analysis.SleepMetricsCalculator;
import com.sleepsense.analysis.dto.AnalysisDetailResponse;
import com.sleepsense.files.FileDocument;
import com.sleepsense.files.dto.FileResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReportSafetyTest {

    private static final String OLD_ADVICE = "Good night. Apply 1-1.5 mA during N2.";

    @ParameterizedTest
    @ValueSource(strings = {
            "Apply 1-1.5 mA during N2.",
            "Use 2mA for ten minutes.",
            "Set it to 0.75 milliamperes.",
            "Consider tDCS before bed.",
            "Electrical stimulation may deepen N3.",
            "Choose a stimulation current of 1.",
            "A current of 1.5 is suitable for REM."
    })
    void withholdsStimulationAdvice(String report) {
        assertEquals(ReportSafety.WITHHELD_NOTICE, ReportSafety.forDisplay(report));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Estimated sleep efficiency: 85.0%.",
            "Your current sleep pattern shows 45.2% N2.",
            "Avoid stimulating activities and caffeine before bed.",
            "EEG records electrical activity of the brain.",
            "REM latency was 90 minutes; N3 made up 18%.",
            "Sleep intensity was highest in the first 2 major cycles."
    })
    void keepsOrdinaryReports(String report) {
        assertEquals(report, ReportSafety.forDisplay(report));
    }

    @Test
    void keepsMissingReports() {
        assertNull(ReportSafety.forDisplay(null));
        assertEquals("", ReportSafety.forDisplay(""));
    }

    @Test
    void savedRecordingIsWithheldButNotModified() {
        FileDocument file = new FileDocument();
        file.setReport(OLD_ADVICE);
        file.setPredictions(List.of(0, 2, 2));

        FileResponse response = FileResponse.from(file);

        assertEquals(ReportSafety.WITHHELD_NOTICE, response.report());
        assertEquals(List.of(0, 2, 2), response.predictions());
        assertEquals(OLD_ADVICE, file.getReport());
    }

    @Test
    void savedAnalysisHasNoAdviceOrCurrentValues() throws Exception {
        AnalysisDocument document = new AnalysisDocument();
        document.setReport(OLD_ADVICE);
        document.setPredictions(List.of(0, 1, 2, 3, 4));
        document.setMetrics(SleepMetricsCalculator.compute(document.getPredictions()));

        AnalysisDetailResponse response = new AnalysisMapper().toDetail(document);
        String json = new ObjectMapper().registerModule(new JavaTimeModule()).writeValueAsString(response);

        assertEquals(ReportSafety.WITHHELD_NOTICE, response.report());
        assertEquals("REM", response.labeledPredictions().get(4).label());
        assertEquals(80.0, response.metrics().get("sleepEfficiencyPercent"));
        assertFalse(json.contains("currentValue"));
        assertEquals(OLD_ADVICE, document.getReport());
    }
}
