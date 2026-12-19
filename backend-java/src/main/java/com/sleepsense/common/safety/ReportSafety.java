package com.sleepsense.common.safety;

import java.util.regex.Pattern;

/**
 * Withholds saved reports that mention electrical stimulation. The project has
 * no evidence for any stimulation setting. Stored text is never modified; only
 * what the API returns changes. Keep the pattern in step with
 * {@code ml/sleepsense/report.py} and {@code frontend/src/utils/reportSafety.ts}.
 */
public final class ReportSafety {

    public static final String WITHHELD_NOTICE =
            "This saved report is hidden because it mentions electrical stimulation, "
                    + "which SleepSense AI does not support. Do not use it as guidance. "
                    + "Your recording and sleep stages are unchanged.";

    private static final Pattern STIMULATION_ADVICE = Pattern.compile(
            "\\d\\s*(?:m|\\u00b5|\\u03bc|u)a\\b"
                    + "|\\b(?:milli|micro)-?amp(?:s|eres?)?\\b"
                    + "|\\b(?:tdcs|tacs|tens)\\s+(?:unit|device|session|therapy|stimulation)"
                    + "|\\bt[da]cs\\b"
                    + "|\\b(?:electro|neuro)-?stimulat"
                    + "|\\b(?:electric(?:al)?|transcranial|cranial|brain|nerve|current)\\s+stimulat"
                    + "|\\bstimulat(?:ion|ing|or)\\s+(?:current|intensity|level|setting|cue|protocol|device|electrode)"
                    + "|\\bcurrent\\s+(?:of|at|between|intensity)\\s+\\d",
            Pattern.CASE_INSENSITIVE);

    private ReportSafety() {
    }

    /** Returns the report, or a notice in its place when it must not be shown. */
    public static String forDisplay(String report) {
        if (report == null || !STIMULATION_ADVICE.matcher(report).find()) {
            return report;
        }
        return WITHHELD_NOTICE;
    }
}
