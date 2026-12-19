/**
 * Withholds saved reports that mention electrical stimulation. The project has
 * no evidence for any stimulation setting. Applied when recordings are loaded,
 * so views, search, copy, download, and print all get the safe text. Keep the
 * pattern in step with ml/sleepsense/report.py and ReportSafety.java.
 */
const STIMULATION_ADVICE = new RegExp(
  [
    /\d\s*(?:m|\u00b5|\u03bc|u)a\b/,
    /\b(?:milli|micro)-?amp(?:s|eres?)?\b/,
    /\b(?:tdcs|tacs|tens)\s+(?:unit|device|session|therapy|stimulation)/,
    /\bt[da]cs\b/,
    /\b(?:electro|neuro)-?stimulat/,
    /\b(?:electric(?:al)?|transcranial|cranial|brain|nerve|current)\s+stimulat/,
    /\bstimulat(?:ion|ing|or)\s+(?:current|intensity|level|setting|cue|protocol|device|electrode)/,
    /\bcurrent\s+(?:of|at|between|intensity)\s+\d/,
  ]
    .map((pattern) => pattern.source)
    .join("|"),
  "i"
);

export const WITHHELD_REPORT_NOTICE =
  "This saved report is hidden because it mentions electrical stimulation, " +
  "which SleepSense AI does not support. Do not use it as guidance. " +
  "Your recording and sleep stages are unchanged.";

export const reportForDisplay = (report?: string): string | undefined =>
  report && STIMULATION_ADVICE.test(report) ? WITHHELD_REPORT_NOTICE : report;
