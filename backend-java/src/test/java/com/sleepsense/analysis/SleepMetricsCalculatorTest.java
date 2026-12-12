package com.sleepsense.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class SleepMetricsCalculatorTest {

    @Test
    void computesStageDurationsAndSleepEfficiency() {
        Map<String, Object> metrics = SleepMetricsCalculator.compute(List.of(0, 1, 2, 3, 4));

        assertEquals(150L, metrics.get("totalDurationSeconds"));
        assertEquals(5, metrics.get("aasmEpochCount"));
        assertEquals(120L, metrics.get("sleepTimeSeconds"));
        assertEquals(80.0, metrics.get("sleepEfficiencyPercent"));
        assertEquals(30, metrics.get("sleepOnsetLatencySeconds"));
        assertEquals(90, metrics.get("remLatencySeconds"));
        assertEquals(0, metrics.get("awakenings"));
        assertEquals(4, metrics.get("stageTransitions"));

        Map<String, Integer> durations = durations(metrics);
        assertEquals(30, durations.get("Wake"));
        assertEquals(30, durations.get("N1"));
        assertEquals(30, durations.get("N2"));
        assertEquals(30, durations.get("N3"));
        assertEquals(30, durations.get("REM"));
        assertEquals(5, durations.size());

        Map<String, Double> percentages = percentages(metrics);
        percentages.values().forEach(value -> assertEquals(20.0, value));
    }

    @Test
    void handlesEmptyPredictions() {
        Map<String, Object> metrics = SleepMetricsCalculator.compute(List.of());

        assertEquals(0L, metrics.get("totalDurationSeconds"));
        assertEquals(0, metrics.get("aasmEpochCount"));
        assertEquals(0L, metrics.get("sleepTimeSeconds"));
        assertEquals(0.0, metrics.get("sleepEfficiencyPercent"));
        assertNull(metrics.get("sleepOnsetLatencySeconds"));
        assertNull(metrics.get("remLatencySeconds"));
        assertEquals(0, metrics.get("awakenings"));
        assertEquals(0, metrics.get("stageTransitions"));
        assertTrue(durations(metrics).values().stream().allMatch(value -> value == 0));
    }

    @Test
    void countsAwakeningsWhenWakeFollowsSleep() {
        Map<String, Object> metrics = SleepMetricsCalculator.compute(List.of(1, 0, 1));

        assertEquals(1, metrics.get("awakenings"));
        assertEquals(2, metrics.get("stageTransitions"));
        assertEquals(60L, metrics.get("sleepTimeSeconds"));
        assertEquals(66.67, metrics.get("sleepEfficiencyPercent"));
    }

    @Test
    void reportsNullRemLatencyWhenNoRemExists() {
        Map<String, Object> metrics = SleepMetricsCalculator.compute(List.of(0, 1, 2, 3));

        assertNull(metrics.get("remLatencySeconds"));
        assertEquals(30, metrics.get("sleepOnsetLatencySeconds"));
    }

    @Test
    void countsOneAasmEpochPerModelEpoch() {
        List<Integer> elevenStages = List.of(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);

        Map<String, Object> metrics = SleepMetricsCalculator.compute(elevenStages);

        assertEquals(11, metrics.get("aasmEpochCount"));
        assertEquals(330L, metrics.get("totalDurationSeconds"));
    }

    @Test
    void labelFrequencyMatchesMlHourConversion() {
        Map<String, Double> frequency = SleepMetricsCalculator.labelFrequency(List.of(0, 0, 1, 2, 2, 2));

        assertEquals(1.0, frequency.get("Wake"));
        assertEquals(0.5, frequency.get("N1"));
        assertEquals(1.5, frequency.get("N2"));
    }

    @Test
    void unknownStagesAreIsolated() {
        Map<String, Object> metrics = SleepMetricsCalculator.compute(List.of(0, 99));

        assertEquals("Unknown", SleepMetricsCalculator.labelFor(99));
        assertEquals("", SleepMetricsCalculator.currentValueFor(99));
        assertEquals(30, durations(metrics).get("Unknown"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Integer> durations(Map<String, Object> metrics) {
        return (Map<String, Integer>) metrics.get("stageDurationsSeconds");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Double> percentages(Map<String, Object> metrics) {
        return (Map<String, Double>) metrics.get("stagePercentages");
    }
}
