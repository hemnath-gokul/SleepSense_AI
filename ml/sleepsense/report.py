"""Sleep report generation with a deterministic local fallback.

Gemini is optional. When no key is configured, the quota is exhausted, or the
SDK fails, the service returns a reproducible summary computed from the stored
predictions instead of failing the request. This keeps report generation
available in air-gapped deployments and tests.
"""

from __future__ import annotations

import os
import re
from collections import Counter

import numpy as np

from .labels import EPOCH_SECONDS, STAGE_CODES, STAGE_NAMES

DISCLAIMER = (
    "This report is generated from an automated sleep-stage estimate and is not a "
    "medical diagnosis. Discuss sleep concerns with a qualified clinician."
)

# Generated text matching this is discarded: the project has no evidence for any
# stimulation setting. Keep in step with ReportSafety.java and reportSafety.ts.
_STIMULATION_ADVICE = re.compile(
    r"\d\s*(?:m|\u00b5|\u03bc|u)a\b"
    r"|\b(?:milli|micro)-?amp(?:s|eres?)?\b"
    r"|\b(?:tdcs|tacs|tens)\s+(?:unit|device|session|therapy|stimulation)"
    r"|\bt[da]cs\b"
    r"|\b(?:electro|neuro)-?stimulat"
    r"|\b(?:electric(?:al)?|transcranial|cranial|brain|nerve|current)\s+stimulat"
    r"|\bstimulat(?:ion|ing|or)\s+(?:current|intensity|level|setting|cue|protocol|device|electrode)"
    r"|\bcurrent\s+(?:of|at|between|intensity)\s+\d",
    re.IGNORECASE,
)


def mentions_stimulation(text: str) -> bool:
    """Whether report text refers to electrical stimulation or a current setting."""

    return _STIMULATION_ADVICE.search(text) is not None


def _stage_seconds(predictions: np.ndarray) -> dict[str, float]:
    counts = Counter(int(value) for value in predictions)
    return {STAGE_NAMES[index]: counts.get(index, 0) * float(EPOCH_SECONDS) for index in STAGE_NAMES}


def summary_metrics(predictions: np.ndarray) -> dict[str, float | int | None]:
    """Deterministic clinical summary used by the fallback report and UI."""

    values = np.asarray(predictions, dtype=np.int64).reshape(-1)
    if values.size == 0:
        return {
            "total_duration_minutes": 0.0,
            "sleep_efficiency_percent": 0.0,
            "sleep_onset_latency_minutes": None,
            "rem_latency_minutes": None,
            "awakenings": 0,
            "stage_transitions": 0,
            "stage_percentages": {},
        }

    seconds = _stage_seconds(values)
    total = float(values.size * EPOCH_SECONDS)
    wake = seconds.get("Wake", 0.0)
    sleep_onset = next((index for index, value in enumerate(values) if value != 0), None)
    first_rem = next((index for index, value in enumerate(values) if value == 4), None)
    rem_latency = None
    if sleep_onset is not None and first_rem is not None and first_rem > sleep_onset:
        rem_latency = (first_rem - sleep_onset) * EPOCH_SECONDS / 60.0

    transitions = int(np.sum(values[1:] != values[:-1])) if values.size > 1 else 0
    awakenings = int(np.sum((values[1:] == 0) & (values[:-1] != 0))) if values.size > 1 else 0
    percentages = {
        stage: round(value * 100.0 / total, 2) for stage, value in seconds.items() if value > 0
    }
    return {
        "total_duration_minutes": round(total / 60.0, 2),
        "sleep_efficiency_percent": round((total - wake) * 100.0 / total, 2),
        "sleep_onset_latency_minutes": None if sleep_onset is None else round(sleep_onset * EPOCH_SECONDS / 60.0, 2),
        "rem_latency_minutes": None if rem_latency is None else round(rem_latency, 2),
        "awakenings": awakenings,
        "stage_transitions": transitions,
        "stage_percentages": percentages,
    }


def fallback_report(predictions: np.ndarray) -> str:
    metrics = summary_metrics(predictions)
    percentages = metrics["stage_percentages"]
    distribution = ", ".join(f"{stage} {percentages[stage]:.1f}%" for stage in STAGE_NAMES.values() if stage in percentages)
    onset = metrics["sleep_onset_latency_minutes"]
    rem = metrics["rem_latency_minutes"]
    lines = [
        f"Estimated total recording time: {metrics['total_duration_minutes']:.1f} minutes.",
        f"Estimated sleep efficiency: {metrics['sleep_efficiency_percent']:.1f}%.",
        f"Estimated sleep onset latency: {'not detected' if onset is None else f'{onset:.1f} minutes'}.",
        f"Estimated REM latency: {'not detected' if rem is None else f'{rem:.1f} minutes'}.",
        f"Stage distribution: {distribution or 'no stages detected'}.",
        f"Stage transitions: {metrics['stage_transitions']}; awakenings from sleep: {metrics['awakenings']}.",
        "",
        DISCLAIMER,
    ]
    return "\n".join(lines)


def _compact_stages(predictions: np.ndarray) -> str:
    return " ".join(STAGE_CODES[int(stage)] for stage in predictions)


def _gemini_report(predictions: np.ndarray) -> tuple[str, str]:
    api_key = os.getenv("GEMINI_API_KEY", "").strip()
    if not api_key or api_key == "your_gemini_api_key_here":
        raise RuntimeError("GEMINI_API_KEY is not configured")

    import google.generativeai as genai  # lazy and optional

    model_name = os.getenv("GEMINI_MODEL", "gemini-2.5-flash").strip() or "gemini-2.5-flash"
    genai.configure(api_key=api_key)
    model = genai.GenerativeModel(
        model_name=model_name,
        generation_config={
            "temperature": 0.2,
            "top_p": 0.95,
            "top_k": 64,
            "max_output_tokens": 1024,
            "response_mime_type": "text/plain",
        },
    )
    metrics = summary_metrics(predictions)
    prompt = (
        "You are writing a concise sleep summary for a consumer sleep-tracking app. "
        "The stages below are 30-second AASM-style epochs (W=Wake, N1/N2/N3, R=REM) "
        "estimated by a model from a single EEG channel. Use plain text only, no "
        "markdown, no diagnosis, and mention that this is not medical advice. Do not "
        "mention or recommend electrical stimulation, devices, or current settings.\n\n"
        f"Deterministic metrics: {metrics}\n\n"
        f"Stage sequence: {_compact_stages(predictions)}\n"
    )
    response = model.generate_content(prompt)
    text = (getattr(response, "text", "") or "").strip()
    if not text:
        raise RuntimeError("Gemini returned an empty report")
    if mentions_stimulation(text):
        raise RuntimeError("Gemini report mentioned electrical stimulation")
    return text, model_name


def generate_report(predictions: np.ndarray) -> dict[str, object]:
    """Return ``{sleep_report, source, report_model}`` without raising."""

    values = np.asarray(predictions, dtype=np.int64).reshape(-1)
    try:
        text, model_name = _gemini_report(values)
        source = "gemini"
    except Exception:
        text = fallback_report(values)
        model_name = "deterministic-fallback"
        source = "fallback"
    return {"sleep_report": text, "source": source, "report_model": model_name}
