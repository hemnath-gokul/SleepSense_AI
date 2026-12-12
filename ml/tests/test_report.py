"""Report generation must never fail: Gemini when configured, fallback otherwise."""

from __future__ import annotations

import sys
import types

import numpy as np
import pytest

from sleepsense.report import DISCLAIMER, fallback_report, generate_report, mentions_stimulation, summary_metrics

STIMULATION_ADVICE = [
    "Apply 1-1.5 mA during N2.",
    "Use 2mA for ten minutes.",
    "Set it to 0.75 milliamperes.",
    "Consider tDCS before bed.",
    "Electrical stimulation may deepen N3.",
    "Choose a stimulation current of 1.",
    "A current of 1.5 is suitable for REM.",
]
ORDINARY_TEXT = [
    "Estimated sleep efficiency: 85.0%.",
    "Your current sleep pattern shows 45.2% N2.",
    "Avoid stimulating activities and caffeine before bed.",
    "EEG records electrical activity of the brain.",
    "REM latency was 90 minutes; N3 made up 18%.",
    "Sleep intensity was highest in the first 2 major cycles.",
]


def test_summary_metrics_on_known_sequence():
    predictions = np.array([0, 1, 2, 2, 4], dtype=np.int64)
    metrics = summary_metrics(predictions)
    assert metrics["total_duration_minutes"] == pytest.approx(2.5)
    assert metrics["sleep_efficiency_percent"] == pytest.approx(80.0)
    assert metrics["sleep_onset_latency_minutes"] == pytest.approx(0.5)
    assert metrics["rem_latency_minutes"] == pytest.approx(1.5)
    assert metrics["awakenings"] == 0
    assert metrics["stage_transitions"] == 3
    assert metrics["stage_percentages"]["N2"] == pytest.approx(40.0)


def test_summary_metrics_counts_awakenings():
    predictions = np.array([0, 2, 2, 0, 2, 0, 2], dtype=np.int64)
    metrics = summary_metrics(predictions)
    assert metrics["awakenings"] == 2


def test_summary_metrics_handles_empty_input():
    metrics = summary_metrics(np.zeros(0, dtype=np.int64))
    assert metrics["total_duration_minutes"] == 0.0
    assert metrics["sleep_onset_latency_minutes"] is None
    assert metrics["stage_percentages"] == {}


def test_fallback_report_is_deterministic_and_has_disclaimer():
    predictions = np.array([0, 1, 2, 3, 4] * 6, dtype=np.int64)
    first = fallback_report(predictions)
    second = fallback_report(predictions)
    assert first == second
    assert "sleep efficiency" in first.lower()
    assert DISCLAIMER in first
    assert "not a medical diagnosis" in DISCLAIMER


def test_generate_report_falls_back_without_api_key(monkeypatch):
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)
    result = generate_report(np.array([0, 2, 2, 4], dtype=np.int64))
    assert set(result) == {"sleep_report", "source", "report_model"}
    assert result["source"] == "fallback"
    assert result["report_model"] == "deterministic-fallback"
    assert result["sleep_report"] == fallback_report(np.array([0, 2, 2, 4]))


def test_generate_report_falls_back_when_gemini_raises(monkeypatch):
    import sleepsense.report as report_module

    def explode(_predictions):
        raise RuntimeError("quota exhausted")

    monkeypatch.setattr(report_module, "_gemini_report", explode)
    result = generate_report(np.array([0, 2], dtype=np.int64))
    assert result["source"] == "fallback"


def test_generate_report_uses_gemini_result(monkeypatch):
    import sleepsense.report as report_module

    monkeypatch.setattr(
        report_module, "_gemini_report", lambda _predictions: ("Clinical summary.", "gemini-test")
    )
    result = generate_report(np.array([0, 2], dtype=np.int64))
    assert result == {
        "sleep_report": "Clinical summary.",
        "source": "gemini",
        "report_model": "gemini-test",
    }


@pytest.mark.parametrize("text", STIMULATION_ADVICE)
def test_stimulation_advice_is_detected(text):
    assert mentions_stimulation(text)


@pytest.mark.parametrize("text", ORDINARY_TEXT)
def test_ordinary_report_text_is_kept(text):
    assert not mentions_stimulation(text)


def _fake_gemini(monkeypatch, reply):
    """Install a stand-in SDK and return the list of prompts it receives."""

    prompts: list[str] = []

    class Model:
        def __init__(self, **_kwargs):
            pass

        def generate_content(self, prompt):
            prompts.append(prompt)
            return types.SimpleNamespace(text=reply)

    sdk = types.ModuleType("google.generativeai")
    sdk.configure = lambda **_kwargs: None
    sdk.GenerativeModel = Model
    package = types.ModuleType("google")
    package.generativeai = sdk
    monkeypatch.setitem(sys.modules, "google", package)
    monkeypatch.setitem(sys.modules, "google.generativeai", sdk)
    monkeypatch.setenv("GEMINI_API_KEY", "test-value")
    return prompts


def test_generated_stimulation_advice_is_replaced_by_the_fallback(monkeypatch):
    prompts = _fake_gemini(monkeypatch, "You slept well. Apply 1-1.5 mA during N2.")
    stages = np.array([0, 2, 2, 4], dtype=np.int64)
    result = generate_report(stages)
    assert result["source"] == "fallback"
    assert result["sleep_report"] == fallback_report(stages)
    assert "Do not mention or recommend electrical stimulation" in prompts[0]


def test_ordinary_generated_report_is_unchanged(monkeypatch):
    _fake_gemini(monkeypatch, "You slept well. N2 was the longest stage.")
    result = generate_report(np.array([0, 2, 2, 4], dtype=np.int64))
    assert result["source"] == "gemini"
    assert result["sleep_report"] == "You slept well. N2 was the longest stage."


def test_fallback_report_never_mentions_stimulation():
    assert not mentions_stimulation(fallback_report(np.array([0, 1, 2, 3, 4] * 6)))
