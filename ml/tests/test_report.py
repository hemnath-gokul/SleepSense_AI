"""Report generation must never fail: Gemini when configured, fallback otherwise."""

from __future__ import annotations

import numpy as np
import pytest

from sleepsense.report import DISCLAIMER, fallback_report, generate_report, summary_metrics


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
