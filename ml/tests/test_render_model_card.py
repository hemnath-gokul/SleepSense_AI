"""Model-card rendering copies measured LORO numbers, never invents them."""

from __future__ import annotations

import json

import pytest

from tools.render_model_card import END, START, inject, main, render

STAGES = ("Wake", "N1", "N2", "N3", "REM")


def _metrics(accuracy: float = 0.6, macro_f1: float = 0.5, kappa: float = 0.4) -> dict:
    return {
        "support": 100,
        "accuracy": accuracy,
        "balanced_accuracy": 0.55,
        "macro_f1": macro_f1,
        "cohen_kappa": kappa,
        "per_class": {
            stage: {"support": 20, "precision": 0.5, "recall": 0.4, "f1": 0.44}
            for stage in STAGES
        },
    }


def _report(*, complete: bool = True) -> dict:
    folds = [
        {
            "recording": "night-a.pt",
            "epoch_metrics": _metrics(accuracy=0.61, macro_f1=0.52, kappa=0.41),
            "raw": _metrics(accuracy=0.58, macro_f1=0.49, kappa=0.38),
        },
        {
            "recording": "night-b.pt",
            "epoch_metrics": _metrics(accuracy=0.64, macro_f1=0.57, kappa=0.46),
            "raw": _metrics(accuracy=0.66, macro_f1=0.59, kappa=0.48),
        },
    ]
    return {
        "generated_at": "2026-01-01T00:00:00+00:00",
        "protocol": "leave-one-recording-out with an inner validation recording",
        "complete": complete,
        "recordings": ["night-a.pt", "night-b.pt"],
        "epochs": 200,
        "folds": folds,
        "aggregate": {
            "epoch_metrics": _metrics(accuracy=0.625, macro_f1=0.545, kappa=0.435),
            "raw_epoch_metrics": _metrics(accuracy=0.62, macro_f1=0.54, kappa=0.43),
            "aasm_metrics": _metrics(accuracy=0.70, macro_f1=0.66, kappa=0.60),
            "mean_epoch_macro_f1": 0.545,
            "std_epoch_macro_f1": 0.025,
        },
    }


def test_render_reports_measured_rows_and_raw_comparison():
    section = render(_report())
    assert "night-a.pt" in section and "night-b.pt" in section
    assert "Viterbi-smoothed" in section
    assert "0.5450" in section  # aggregate smoothed macro F1
    assert "0.5400" in section  # aggregate raw macro F1
    assert "Raw macro F1" in section
    assert "| 0.4900 |" in section and "| 0.5900 |" in section  # raw macro F1 column
    for stage in STAGES:
        assert f"| {stage} |" in section


def test_inject_replaces_only_the_marked_section(tmp_path):
    card = tmp_path / "MODEL_CARD.md"
    card.write_text(
        f"# Card\n\nBefore.\n\n{START}\nold text\n{END}\n\nAfter.\n", encoding="utf-8"
    )
    inject(card, "new metrics")
    text = card.read_text(encoding="utf-8")
    assert "Before." in text and "After." in text
    assert "new metrics" in text
    assert "old text" not in text


def test_main_refuses_incomplete_report(tmp_path):
    report_path = tmp_path / "loro-report.json"
    report_path.write_text(json.dumps(_report(complete=False)), encoding="utf-8")
    with pytest.raises(SystemExit) as excinfo:
        main(["--report", str(report_path), "--print"])
    assert "incomplete" in str(excinfo.value.code).lower()


def test_main_prints_complete_report(tmp_path, capsys):
    report_path = tmp_path / "loro-report.json"
    report_path.write_text(json.dumps(_report()), encoding="utf-8")
    assert main(["--report", str(report_path), "--print"]) == 0
    assert "Aggregate across all held-out epochs" in capsys.readouterr().out
