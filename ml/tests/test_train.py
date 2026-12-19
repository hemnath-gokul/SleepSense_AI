"""Training loop, split logic, checkpoints, and evaluation plumbing."""

from __future__ import annotations

import json
from dataclasses import replace
from pathlib import Path

import numpy as np
import pytest

torch = pytest.importorskip("torch")

from sleepsense.config import load_config
from sleepsense.metrics import (
    confusion_matrix,
    evaluate_recording,
    metrics_from_confusion,
)
from sleepsense.preprocessing import prepare_epochs
from sleepsense.train import (
    PreparedRecording,
    _class_weights,
    augment,
    evaluate_fold,
    prepare_recordings,
    save_checkpoint,
    split_indices,
    train_model,
)

from tests.helpers import make_bundle, make_epochs


def test_split_indices_without_test_holds_out_last_recording():
    train, validation, test = split_indices(7, None)
    assert validation == 6
    assert test is None
    assert train == [0, 1, 2, 3, 4, 5]


def test_split_indices_loro_uses_a_disjoint_validation_recording():
    for test_index in range(5):
        train, validation, test = split_indices(5, test_index)
        assert test == test_index
        assert validation == (test_index + 1) % 5
        assert test_index not in train
        assert validation not in train
        assert len(train) == 3
        assert len(set(train) | {test_index, validation}) == 5


def test_split_indices_requires_three_recordings_for_loro():
    with pytest.raises(ValueError):
        split_indices(2, 0)


def test_augment_preserves_shape_and_is_seeded():
    batch = make_epochs(np.random.default_rng(0), count=6, samples=750)
    first = augment(batch, np.random.default_rng(4), load_config().train)
    second = augment(batch, np.random.default_rng(4), load_config().train)
    assert first.shape == batch.shape
    assert first.dtype == np.float32
    assert np.array_equal(first, second)
    assert not np.array_equal(first, batch)


def test_augment_can_be_disabled():
    batch = make_epochs(np.random.default_rng(1), count=4, samples=750)
    config = replace(
        load_config().train,
        time_shift_samples=0,
        amplitude_scale=0.0,
        noise_std=0.0,
    )
    assert np.array_equal(augment(batch, np.random.default_rng(0), config), batch)


def test_class_weights_balance_imbalanced_labels():
    weights = _class_weights(np.array([0] * 90 + [1, 2, 3, 4]))
    assert weights[0] < weights[1]
    assert np.allclose(weights[[1, 2, 3, 4]], weights[1])


def test_prepare_recordings_filters_unlabelled(tmp_path, config):
    make_bundle(
        tmp_path / "labelled.pt",
        make_epochs(np.random.default_rng(2), count=6),
        np.array([0, 1, 2, 3, 4, 0]),
    )
    from sleepsense.data import discover_recordings

    recordings = discover_recordings(tmp_path, config.preprocess)
    prepared = prepare_recordings(recordings, config)
    assert len(prepared) == 1
    assert prepared[0].epochs.shape == (6, 750)
    assert len(prepared[0]) == 6


@pytest.fixture
def tiny_config(tmp_path):
    base = load_config(Path("configs/does-not-exist.yaml"))
    return replace(
        base,
        version="unit-v1",
        artifacts_dir=tmp_path / "artifacts",
        model=replace(base.model, embed_dim=16, gru_hidden=8, context_epochs=11, dropout=0.0),
        train=replace(
            base.train,
            batch_size=16,
            max_epochs=1,
            patience=2,
            train_stride=1,
            time_shift_samples=4,
        ),
    )


@pytest.fixture
def prepared_dataset(tmp_path, tiny_config):
    recordings = []
    rng = np.random.default_rng(9)
    for index in range(4):
        epochs = make_epochs(rng, count=24)
        labels = np.arange(24, dtype=np.int64) % 5
        recordings.append(
            PreparedRecording(
                name=f"rec-{index}.pt",
                epochs=prepare_epochs(epochs, tiny_config.preprocess),
                labels=labels,
                digest=f"digest-{index}",
            )
        )
    return recordings


def test_train_model_returns_metadata_and_calibration(prepared_dataset, tiny_config):
    model, metadata = train_model(
        prepared_dataset,
        train_indices=[0, 1],
        validation_index=2,
        config=tiny_config,
        max_epochs=1,
        max_batches=1,
    )
    assert model.count_parameters() < 5_000_000
    assert metadata["training"]["best_epoch"] == 1
    assert 0.0 < metadata["temperature"] <= 20.0
    transitions = np.asarray(metadata["transitions"])
    assert transitions.shape == (5, 5)
    assert np.allclose(transitions.sum(axis=1), 1.0)
    assert metadata["training"]["raw_metrics"]["support"] == 24
    assert metadata["training"]["parameter_count"] == model.count_parameters()


def test_evaluate_fold_reports_raw_and_smoothed(prepared_dataset, tiny_config):
    model, metadata = train_model(
        prepared_dataset,
        train_indices=[0, 1],
        validation_index=3,
        config=tiny_config,
        max_epochs=1,
        max_batches=1,
    )
    report = evaluate_fold(prepared_dataset, test_index=2, model=model, metadata=metadata, config=tiny_config)
    assert report["recording"] == "rec-2.pt"
    assert report["epochs"] == 24
    assert set(report["epoch_metrics"]) >= {"accuracy", "macro_f1", "cohen_kappa"}
    assert report["raw"]["support"] == 24
    assert report["aasm_metrics"]["support"] == 24


def test_save_checkpoint_writes_metadata_and_manifest(prepared_dataset, tiny_config):
    model, metadata = train_model(
        prepared_dataset,
        train_indices=[0, 1],
        validation_index=2,
        config=tiny_config,
        max_epochs=1,
        max_batches=1,
    )
    checkpoint, onnx_path = save_checkpoint(
        model,
        metadata,
        tiny_config.artifacts_dir,
        "unit-v1",
        tiny_config,
        activate=True,
        export=False,
    )
    assert checkpoint.exists()
    assert onnx_path is None
    payload = json.loads((tiny_config.artifacts_dir / "unit-v1.json").read_text(encoding="utf-8"))
    assert payload["version"] == "unit-v1"
    assert payload["model_epoch_samples"] == 750
    assert payload["preprocess"]["model_rate"] == 250
    assert payload["classes"] == ["Wake", "N1", "N2", "N3", "REM"]
    manifest = json.loads((tiny_config.artifacts_dir / "manifest.json").read_text(encoding="utf-8"))
    assert manifest["active_version"] == "unit-v1"


def test_run_loro_resume_reuses_finished_folds(
    prepared_dataset, tiny_config, tmp_path, monkeypatch
):
    from sleepsense import train as train_module

    output = tmp_path / "loro.json"
    calls: list[int] = []

    def fake_train_model(prepared, train_indices, validation_index, config, **kwargs):
        calls.append(validation_index)
        return None, {"training": {"best_epoch": 1}}

    def fake_evaluate_fold(prepared, test, model, metadata, config):
        labels = prepared[test].labels
        report = evaluate_recording(labels, labels)
        report["raw"] = metrics_from_confusion(confusion_matrix(labels, labels))
        report["recording"] = prepared[test].name
        report["epochs"] = int(len(labels))
        report["temperature"] = 1.0
        return report

    monkeypatch.setattr(train_module, "train_model", fake_train_model)
    monkeypatch.setattr(train_module, "evaluate_fold", fake_evaluate_fold)

    train_module.run_loro(
        prepared_dataset, tiny_config, output, max_epochs=1, max_batches=1
    )
    assert len(calls) == len(prepared_dataset)

    calls.clear()
    report = train_module.run_loro(
        prepared_dataset,
        tiny_config,
        output,
        max_epochs=1,
        max_batches=1,
        resume=True,
    )
    assert calls == []  # every fold was already finished
    assert report["complete"] is True
    assert [fold["recording"] for fold in report["folds"]] == [
        recording.name for recording in prepared_dataset
    ]
    assert report["aggregate"]["epoch_metrics"]["support"] == 24 * len(prepared_dataset)
    assert output.with_suffix(".md").exists()


def test_evaluate_recording_grouping_is_consistent():
    labels = np.tile(np.arange(5), 10)
    predictions = np.roll(labels, 1)
    result = evaluate_recording(labels, predictions)
    assert result["epoch_metrics"]["support"] == 50
    assert result["aasm_metrics"]["support"] == 50
