package com.sleepsense.analysis;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic clinical metrics derived from 30-second model epochs.
 *
 * <p>The model scores 30-second windows, the same length AASM staging uses, so
 * one model epoch is one AASM epoch. Nothing here is model output: every value is arithmetic over the
 * stored prediction list, which keeps reports reproducible.</p>
 */
public final class SleepMetricsCalculator {

    public static final int MODEL_EPOCH_SECONDS = 30;
    public static final int MODEL_EPOCHS_PER_AASM_EPOCH = 1;

    private static final Map<Integer, String> STAGE_LABELS = Map.of(
            0, "Wake",
            1, "N1",
            2, "N2",
            3, "N3",
            4, "REM");

    private static final Map<Integer, String> CURRENT_VALUES = Map.of(
            0, "1-2",
            1, "1-1.5",
            2, "1-1.5",
            3, "0.75-1.5",
            4, "1-2");

    private static final String UNKNOWN = "Unknown";

    private SleepMetricsCalculator() {
    }

    public static Map<String, Object> compute(List<Integer> predictions) {
        List<Integer> stages = predictions == null ? List.of() : predictions;
        int total = stages.size();

        Map<String, Integer> durations = new LinkedHashMap<>();
        durations.put("Wake", 0);
        durations.put("N1", 0);
        durations.put("N2", 0);
        durations.put("N3", 0);
        durations.put("REM", 0);
        durations.put(UNKNOWN, 0);

        for (Integer stage : stages) {
            durations.merge(labelFor(stage), MODEL_EPOCH_SECONDS, Integer::sum);
        }
        durations.remove(UNKNOWN, 0);

        long totalDurationSeconds = (long) total * MODEL_EPOCH_SECONDS;
        Map<String, Double> percentages = new LinkedHashMap<>();
        durations.forEach((stage, seconds) -> percentages.put(stage, percentage(seconds, totalDurationSeconds)));

        int wakeSeconds = durations.getOrDefault("Wake", 0);
        long sleepTimeSeconds = totalDurationSeconds - wakeSeconds;

        Integer sleepOnset = firstIndex(stages, stage -> stage != null && stage != 0);
        Integer firstRem = firstIndex(stages, stage -> stage != null && stage == 4);

        Integer sleepOnsetLatency = sleepOnset == null ? null : sleepOnset * MODEL_EPOCH_SECONDS;
        Integer remLatency = null;
        if (sleepOnset != null && firstRem != null && firstRem > sleepOnset) {
            remLatency = (firstRem - sleepOnset) * MODEL_EPOCH_SECONDS;
        }

        int awakenings = 0;
        int transitions = 0;
        for (int index = 1; index < stages.size(); index++) {
            Integer previous = stages.get(index - 1);
            Integer current = stages.get(index);
            if (!java.util.Objects.equals(previous, current)) {
                transitions++;
                if (Integer.valueOf(0).equals(current)) {
                    awakenings++;
                }
            }
        }

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("totalDurationSeconds", totalDurationSeconds);
        metrics.put("aasmEpochCount", (total + MODEL_EPOCHS_PER_AASM_EPOCH - 1) / MODEL_EPOCHS_PER_AASM_EPOCH);
        metrics.put("stageDurationsSeconds", durations);
        metrics.put("stagePercentages", percentages);
        metrics.put("sleepTimeSeconds", sleepTimeSeconds);
        metrics.put("sleepEfficiencyPercent", percentage(sleepTimeSeconds, totalDurationSeconds));
        metrics.put("sleepOnsetLatencySeconds", sleepOnsetLatency);
        metrics.put("remLatencySeconds", remLatency);
        metrics.put("awakenings", awakenings);
        metrics.put("stageTransitions", transitions);
        return metrics;
    }

    public static Map<String, Double> labelFrequency(List<Integer> predictions) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (predictions != null) {
            for (Integer stage : predictions) {
                counts.merge(labelFor(stage), 1, Integer::sum);
            }
        }
        Map<String, Double> frequency = new LinkedHashMap<>();
        counts.forEach((label, count) -> frequency.put(label, round(count * (double) MODEL_EPOCH_SECONDS / 60)));
        return frequency;
    }

    public static String labelFor(Integer stage) {
        return STAGE_LABELS.getOrDefault(stage, UNKNOWN);
    }

    public static String currentValueFor(Integer stage) {
        return CURRENT_VALUES.getOrDefault(stage, "");
    }

    private static Integer firstIndex(List<Integer> stages, java.util.function.Predicate<Integer> predicate) {
        for (int index = 0; index < stages.size(); index++) {
            if (predicate.test(stages.get(index))) {
                return index;
            }
        }
        return null;
    }

    private static double percentage(long part, long total) {
        if (total <= 0) {
            return 0.0;
        }
        return round(part * 100.0 / total);
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
