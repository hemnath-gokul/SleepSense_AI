"""Inference runtime: page stability, fallback layers, and explainability."""

from __future__ import annotations

import json
import shutil
from dataclasses import replace
from pathlib import Path

import numpy as np
import pytest

from sleepsense.config import load_config
from sleepsense.artifacts import ArtifactIntegrityError, write_manifest
from sleepsense.labels import NUM_CLASSES, STAGE_NAMES, current_value, stage_name
from sleepsense.runtime import (
    HEURISTIC_VERSION,
    LEGACY_VERSION,
    LEGACY_WEIGHTS,
    Predictor,
    label_frequency,
    labeled_predictions,
    read_metadata,
)

from tests.helpers import make_epochs


def test_health_labels_keep_legacy_shape():
    labels = labeled_predictions(np.array([0, 2, 4]))
    assert labels == [
        {"Label": "Wake", "currentValue": "1-2"},
        {"Label": "N2", "currentValue": "1-1.5"},
        {"Label": "REM", "currentValue": "1-2"},
    ]
    assert stage_name(9) == "Unknown (9)"
    assert current_value(9) == ""


def test_label_frequency_is_minutes_per_stage():
    frequency = label_frequency(np.array([0, 0, 0, 2, 2]))
    assert frequency == {"Wake": 1.5, "N2": 1.0}
    assert sum(frequency.values()) == pytest.approx(2.5)


def test_heuristic_runtime_is_deterministic(config):
    predictor = Predictor(config)
    epochs = make_epochs(np.random.default_rng(1), count=12)
    first = predictor.predict_epochs(epochs, cache_key="a")
    second = Predictor(config).predict_epochs(epochs, cache_key="a")
    assert first.backend == "heuristic"
    assert first.model_version == HEURISTIC_VERSION
    assert np.array_equal(first.logits, second.logits)
    assert np.array_equal(first.predictions, second.predictions)
    assert first.probabilities.shape == (12, NUM_CLASSES)
    assert np.allclose(first.probabilities.sum(axis=1), 1.0, atol=1e-6)


def test_predictions_do_not_depend_on_batch_size(config):
    predictor = Predictor(replace(config, inference=replace(config.inference, batch_size=3)))
    epochs = make_epochs(np.random.default_rng(2), count=9)
    batched = predictor.predict_epochs(epochs)
    single = Predictor(replace(config, inference=replace(config.inference, batch_size=64))).predict_epochs(epochs)
    assert np.array_equal(batched.logits, single.logits)


def test_prediction_of_a_page_matches_the_full_recording(config):
    predictor = Predictor(config)
    epochs = make_epochs(np.random.default_rng(3), count=20)
    full = predictor.predict_epochs(epochs)
    # The API serves pages by slicing one full-recording result.
    page = full.predictions[5:10]
    assert np.array_equal(predictor.predict_epochs(epochs).predictions[5:10], page)
    # The heuristic backend has no temporal context, so a standalone page agrees.
    standalone = predictor.predict_epochs(epochs[5:10])
    assert np.array_equal(standalone.predictions, page)


def test_describe_reports_input_contract(config):
    status = Predictor(config).describe()
    assert status["backend"] == "heuristic"
    assert status["model_version"] == HEURISTIC_VERSION
    assert status["input_sample_rate"] == 250
    assert status["input_epoch_samples"] == 750
    assert status["epoch_seconds"] == 30.0
    assert status["model_loaded"] is False


def test_legacy_weights_are_detected_when_present(tmp_path):
    """The shipped legacy checkpoint is used when no Phase 5 artifact exists."""

    source = Path(__file__).resolve().parent.parent / LEGACY_WEIGHTS
    if not source.exists():  # pragma: no cover - artifact is gitignored in some clones
        pytest.skip("legacy weights unavailable")
    shutil.copyfile(source, tmp_path / LEGACY_WEIGHTS)
    config = replace(load_config(), artifacts_dir=tmp_path / "missing-artifacts")
    predictor = Predictor(config)
    status = predictor.describe()
    assert status["backend"] == "legacy"
    assert status["model_version"] == LEGACY_VERSION
    result = predictor.predict_epochs(make_epochs(np.random.default_rng(4), count=4))
    assert result.backend == "legacy"
    assert result.predictions.shape == (4,)


def test_explain_rejects_out_of_range_epoch(config):
    predictor = Predictor(config)
    with pytest.raises(IndexError):
        predictor.explain(make_epochs(np.random.default_rng(5), count=5), 5)


def test_explain_returns_normalised_importance(config):
    predictor = Predictor(config)
    explanation = predictor.explain(make_epochs(np.random.default_rng(6), count=6), 2)
    assert explanation["epoch_index"] == 2
    assert explanation["method"] == "single-epoch"  # heuristic backend has no context
    assert explanation["inference_backend"] == "heuristic"
    assert len(explanation["importance"]) == explanation["context_epochs"]
    assert sum(explanation["importance"]) == pytest.approx(1.0, abs=1e-4)
    assert explanation["predicted_stage"] in STAGE_NAMES.values()


def test_read_metadata_ignores_broken_files(tmp_path):
    assert read_metadata(None) == {}
    broken = tmp_path / "broken.json"
    broken.write_text("{not json", encoding="utf-8")
    assert read_metadata(broken) == {}
    assert read_metadata(tmp_path / "missing.json") == {}


def test_smoothing_uses_checkpoint_transitions(tmp_path):
    artifacts = tmp_path / "artifacts"
    artifacts.mkdir()
    sticky = np.full((NUM_CLASSES, NUM_CLASSES), 0.01)
    np.fill_diagonal(sticky, 0.96)
    (artifacts / "manifest.json").write_text(
        json.dumps({"active_version": "fake-v1"}), encoding="utf-8"
    )
    (artifacts / "fake-v1.json").write_text(
        json.dumps(
            {
                "version": "fake-v1",
                "temperature": 1.0,
                "smoothing": True,
                "transitions": sticky.tolist(),
                "model": {"context_epochs": 11},
            }
        ),
        encoding="utf-8",
    )
    config = replace(
        load_config(),
        artifacts_dir=artifacts,
        inference=replace(load_config().inference, smoothing=True),
    )
    predictor = Predictor(config)
    epochs = make_epochs(np.random.default_rng(7), count=30)
    result = predictor.predict_epochs(epochs)
    # No trained weights are present, so the heuristic logits run, but the
    # checkpoint's smoothing metadata must still be applied.
    assert result.smoothed is True
    assert result.predictions.shape == (30,)


def test_prediction_mode_defaults_to_raw(config):
    status = Predictor(config).describe()
    assert status["prediction_mode"] == "raw"
    assert status["smoothing"] is False


def test_prediction_mode_env_override(monkeypatch):
    monkeypatch.setenv("ML_PREDICTION_MODE", "smoothed")
    loaded = load_config(Path("configs/does-not-exist.yaml"))
    assert loaded.inference.smoothing is True


def test_ready_fails_closed_without_an_allowed_backend(config, monkeypatch):
    monkeypatch.setenv("ML_ALLOW_FALLBACK", "false")

    ready, reason = Predictor(config).ready()

    assert ready is False
    assert "heuristic" in (reason or "")


def test_ready_allows_the_dev_fallback(config, monkeypatch):
    monkeypatch.setenv("ML_ALLOW_FALLBACK", "true")

    ready, reason = Predictor(config).ready()

    assert ready is True
    assert "fallback" in (reason or "")


def test_predictor_rejects_tampered_metadata(tmp_path):
    artifacts = tmp_path / "artifacts"
    artifacts.mkdir()
    metadata = artifacts / "fake-v1.json"
    metadata.write_text(json.dumps({"version": "fake-v1"}), encoding="utf-8")
    write_manifest(artifacts, [metadata], active_version="fake-v1")
    metadata.write_text(json.dumps({"version": "fake-v2"}), encoding="utf-8")

    with pytest.raises(ArtifactIntegrityError, match="SHA-256 mismatch"):
        Predictor(replace(load_config(), artifacts_dir=artifacts))
