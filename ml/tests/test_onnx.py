"""ONNX export parity and runtime fallback behaviour."""

from __future__ import annotations

import json
from dataclasses import replace

import numpy as np
import pytest

torch = pytest.importorskip("torch")
ort = pytest.importorskip("onnxruntime")

from sleepsense.config import load_config
from sleepsense.data import window_matrix
from sleepsense.models import TemporalSleepNet
from sleepsense.preprocessing import model_epoch_samples, prepare_epochs
from sleepsense.runtime import Predictor
from sleepsense.train import export_onnx, save_checkpoint

from tests.helpers import make_epochs


@pytest.fixture
def tiny_config(tmp_path):
    base = load_config()
    return replace(
        base,
        version="test-v1",
        artifacts_dir=tmp_path / "artifacts",
        model=replace(base.model, embed_dim=16, gru_hidden=8, context_epochs=11, dropout=0.0),
    )


def test_onnx_export_matches_torch(tiny_config):
    model = TemporalSleepNet(tiny_config.model).eval()
    path = tiny_config.artifacts_dir / "test-v1.onnx"
    export_onnx(
        model,
        path,
        tiny_config.model.context_epochs,
        model_epoch_samples(tiny_config.preprocess),
    )
    assert path.exists()

    untrained = Predictor(tiny_config)
    # Nothing is installed yet, so the predictor must not claim ONNX.
    assert untrained.describe()["backend"] != "onnx"

    session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    inp = np.random.default_rng(0).normal(size=(2, 11, 750)).astype(np.float32)
    expected = model(torch.from_numpy(inp)).detach().numpy()
    actual = session.run(None, {"epochs": inp})[0]
    assert np.allclose(expected, actual, atol=1e-4)


def test_runtime_uses_onnx_and_matches_torch(tiny_config):
    model = TemporalSleepNet(tiny_config.model).eval()
    metadata = {
        "version": "test-v1",
        "temperature": 1.0,
        "smoothing": False,
        "model": {
            "embed_dim": 16,
            "gru_hidden": 8,
            "context_epochs": 11,
            "dropout": 0.0,
            "num_classes": 5,
        },
    }
    save_checkpoint(
        model,
        metadata,
        tiny_config.artifacts_dir,
        "test-v1",
        tiny_config,
        activate=True,
        export=True,
    )
    predictor = Predictor(tiny_config)
    status = predictor.describe()
    assert status["backend"] == "onnx"
    assert status["model_version"] == "test-v1"
    assert status["context_epochs"] == 11

    epochs = make_epochs(np.random.default_rng(1), count=16)
    prepared = prepare_epochs(epochs, tiny_config.preprocess)
    windows = window_matrix(prepared, np.arange(len(prepared)), 11)
    with torch.no_grad():
        expected = model(torch.from_numpy(windows)).numpy()

    result = predictor.predict_epochs(epochs, cache_key="onnx-parity")
    assert result.backend == "onnx"
    assert result.logits.shape == (16, 5)
    assert np.allclose(result.logits, expected, atol=1e-4)


def test_runtime_falls_back_to_torch_when_onnx_is_corrupt(tiny_config):
    model = TemporalSleepNet(tiny_config.model).eval()
    artifacts = tiny_config.artifacts_dir
    artifacts.mkdir(parents=True, exist_ok=True)
    metadata = {"version": "test-v1", "model": {"embed_dim": 16, "gru_hidden": 8, "context_epochs": 11}}
    (artifacts / "test-v1.pt").write_bytes(b"")
    torch.save(model.state_dict(), artifacts / "test-v1.pt")
    (artifacts / "test-v1.json").write_text(json.dumps(metadata), encoding="utf-8")
    (artifacts / "manifest.json").write_text(
        json.dumps({"active_version": "test-v1"}), encoding="utf-8"
    )
    (artifacts / "test-v1.onnx").write_bytes(b"not a valid onnx model")

    predictor = Predictor(tiny_config)
    result = predictor.predict_epochs(make_epochs(np.random.default_rng(2), count=4))
    assert result.backend == "torch"
    assert result.logits.shape == (4, 5)
