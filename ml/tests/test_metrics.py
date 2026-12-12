"""Metrics, AASM grouping, and aggregate scoring."""

from __future__ import annotations

import numpy as np
import pytest

from sleepsense.labels import NUM_CLASSES
from sleepsense.metrics import (
    aasm_majority,
    aggregate_confusions,
    confusion_matrix,
    evaluate_recording,
    kappa_from_matrix,
    markdown_row,
    metrics_from_confusion,
)


def test_perfect_predictions_score_one():
    labels = np.array([0, 1, 2, 3, 4] * 4)
    metrics = metrics_from_confusion(confusion_matrix(labels, labels))
    assert metrics["accuracy"] == 1.0
    assert metrics["macro_f1"] == 1.0
    assert metrics["cohen_kappa"] == 1.0
    assert metrics["balanced_accuracy"] == 1.0
    assert metrics["support"] == 20


def test_known_confusion_values():
    labels = np.array([0, 0, 1, 1])
    predictions = np.array([0, 0, 0, 1])
    matrix = confusion_matrix(labels, predictions)
    assert matrix.tolist() == [[2, 0, 0, 0, 0], [1, 1, 0, 0, 0], [0, 0, 0, 0, 0], [0, 0, 0, 0, 0], [0, 0, 0, 0, 0]]
    metrics = metrics_from_confusion(matrix)
    assert metrics["accuracy"] == 0.75
    assert metrics["per_class"]["Wake"]["precision"] == pytest.approx(2 / 3, abs=1e-4)
    assert metrics["per_class"]["N1"]["recall"] == 0.5
    assert metrics["per_class"]["N1"]["precision"] == 1.0
    assert metrics["per_class"]["N1"]["f1"] == pytest.approx(2 / 3, abs=1e-4)
    # Only classes present in the labels enter macro-F1.
    assert metrics["macro_f1"] == pytest.approx((0.8 + 2 / 3) / 2, abs=1e-4)


def test_kappa_matches_sklearn_style_formula():
    labels = np.array([0, 0, 1, 1, 2, 2])
    predictions = np.array([0, 1, 1, 1, 2, 0])
    matrix = confusion_matrix(labels, predictions)
    observed = 4 / 6
    expected = 12 / 36  # (row totals * column totals) / n^2
    assert kappa_from_matrix(matrix) == pytest.approx((observed - expected) / (1 - expected))
    assert kappa_from_matrix(matrix) == pytest.approx(0.5)


def test_metrics_handle_empty_matrix():
    metrics = metrics_from_confusion(np.zeros((NUM_CLASSES, NUM_CLASSES), dtype=np.int64))
    assert metrics["accuracy"] == 0.0
    assert metrics["support"] == 0


def test_confusion_ignores_out_of_range_values():
    matrix = confusion_matrix(np.array([0, 9]), np.array([0, 1]))
    assert matrix.sum() == 1


def test_aasm_majority_groups_ten_epochs():
    epochs = np.array([0] * 10 + [2] * 10, dtype=np.int64)
    assert aasm_majority(epochs, group=10).tolist() == [0, 2]


def test_aasm_majority_ties_continue_previous_stage():
    # 5x Wake / 5x N1 tie in the second epoch keeps the first stage (Wake).
    epochs = np.array([1] * 10 + [0] * 5 + [1] * 5, dtype=np.int64)
    assert aasm_majority(epochs, group=10).tolist() == [1, 1]


def test_aasm_majority_first_epoch_tie_uses_first_sample():
    epochs = np.array([3] * 5 + [4] * 5, dtype=np.int64)
    assert aasm_majority(epochs, group=10).tolist() == [3]


def test_aasm_majority_handles_partial_trailing_group():
    epochs = np.full(25, 2, dtype=np.int64)
    assert aasm_majority(epochs, group=10).tolist() == [2, 2, 2]


def test_evaluate_recording_reports_both_resolutions():
    labels = np.tile(np.arange(NUM_CLASSES), 20)
    predictions = np.roll(labels, 1)
    result = evaluate_recording(labels, predictions)
    assert set(result) == {"epoch_metrics", "aasm_metrics"}
    assert result["epoch_metrics"]["support"] == 100
    assert result["aasm_metrics"]["support"] == 100
    assert 0.0 <= result["aasm_metrics"]["macro_f1"] <= 1.0


def test_aggregate_confusions_sums_support():
    rng = np.random.default_rng(2)
    labels = rng.integers(0, NUM_CLASSES, 30)
    matrices = [confusion_matrix(labels, labels), confusion_matrix(labels, labels)]
    aggregate = aggregate_confusions(matrices)
    assert aggregate["support"] == 60
    assert aggregate["accuracy"] == 1.0


def test_aggregate_confusions_empty():
    aggregate = aggregate_confusions([])
    assert aggregate["support"] == 0


def test_markdown_row_formats_metrics():
    metrics = metrics_from_confusion(confusion_matrix(np.arange(NUM_CLASSES), np.arange(NUM_CLASSES)))
    row = markdown_row("recording.pt", metrics)
    assert row.startswith("| recording.pt | 5 |")
    assert row.endswith("|")
