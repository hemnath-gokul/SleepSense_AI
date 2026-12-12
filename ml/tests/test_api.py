"""HTTP contract tests for the FastAPI layer.

The legacy field names and endpoints are asserted byte-for-byte; Phase 5
fields are only checked for presence and shape.
"""

from __future__ import annotations

import time

import jwt
import numpy as np
import pytest
from fastapi.testclient import TestClient

import api
from sleepsense.runtime import Predictor, label_frequency
from sleepsense.security import jwt_signing_key

from tests.helpers import make_bundle, make_epochs


@pytest.fixture
def client(tmp_path, config, monkeypatch):
    predictor = Predictor(config)

    monkeypatch.setattr(api, "CONFIG", config)
    monkeypatch.setattr(api, "get_predictor", lambda: predictor)
    monkeypatch.setattr(api, "model_status", lambda: predictor.describe())
    monkeypatch.setenv("ML_UPLOAD_ROOT", str(tmp_path))
    monkeypatch.setenv("ML_RATE_LIMIT_PER_MINUTE", "10000")
    monkeypatch.delenv("ML_AUTH_MODE", raising=False)
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)
    with TestClient(api.app) as test_client:
        yield test_client


@pytest.fixture
def recording_file(tmp_path, config):
    path = tmp_path / "recording.npy"
    np.save(path, make_epochs(np.random.default_rng(21), count=8))
    return path


def test_health_reports_version_and_formats(client):
    response = client.get("/health")
    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "ok"
    assert body["degraded"] is True  # heuristic backend
    assert body["supported_formats"] == [".sseeg", ".npy", ".edf"]
    assert body["legacy_formats"] == [".pt"]
    assert body["model_version"]
    assert body["input_epoch_samples"] == 750
    assert body["auth_mode"] == "none"
    assert body["prediction_mode"] == "raw"


def test_health_ready_reports_the_loaded_backend(client):
    response = client.get("/health/ready")
    assert response.status_code == 200
    body = response.json()
    assert body["ready"] is True
    assert body["fallback"].startswith("using fallback")


def test_ready_and_predict_fail_closed_without_an_allowed_backend(
    client, recording_file, monkeypatch
):
    monkeypatch.setenv("ML_ALLOW_FALLBACK", "false")

    ready = client.get("/health/ready")
    assert ready.status_code == 503
    assert "heuristic" in ready.json()["reason"]

    predicted = client.post("/predict", json={"file_path": str(recording_file)})
    assert predicted.status_code == 503
    assert "heuristic" in predicted.json()["detail"]


def test_predict_keeps_legacy_fields(client, recording_file):
    response = client.post("/predict", json={"file_path": str(recording_file)})
    assert response.status_code == 200
    body = response.json()

    legacy_fields = {
        "predictions",
        "labeled_preds",
        "label_frequency",
        "page",
        "page_size",
        "total_trials",
        "samples",
    }
    assert legacy_fields.issubset(body)
    assert body["page"] == 1
    assert body["page_size"] == 8
    assert body["total_trials"] == 8
    assert len(body["predictions"]) == 8
    assert all(isinstance(value, int) for value in body["predictions"])
    assert body["labeled_preds"][0].keys() == {"Label", "currentValue"}
    assert len(body["labeled_preds"]) == 8
    assert sum(body["label_frequency"].values()) == pytest.approx(8 * 30 / 60)
    assert body["label_frequency"] == label_frequency(np.array(body["predictions"]))
    assert np.asarray(body["samples"]).shape == (8, 3000)


def test_predict_adds_phase5_fields(client, recording_file):
    body = client.post("/predict", json={"file_path": str(recording_file)}).json()
    assert body["model_version"]
    assert body["inference_backend"] in {"heuristic", "legacy", "torch", "onnx"}
    assert body["class_labels"] == ["Wake", "N1", "N2", "N3", "REM"]
    assert len(body["confidence"]) == 8
    assert np.asarray(body["probabilities"]).shape == (8, 5)
    assert len(body["raw_predictions"]) == 8
    assert body["prediction_mode"] == "raw"
    assert body["smoothed"] is False


def test_predict_pagination(client, recording_file):
    first = client.post(
        "/predict", params={"page": 1, "page_size": 3}, json={"file_path": str(recording_file)}
    ).json()
    second = client.post(
        "/predict", params={"page": 2, "page_size": 3}, json={"file_path": str(recording_file)}
    ).json()
    assert len(first["predictions"]) == 3
    assert len(second["predictions"]) == 3
    assert first["page"] == 1 and second["page"] == 2
    assert first["page_size"] == 3
    # Every page carries the stages for the whole recording, so a client never
    # has to treat one page as the full night.
    assert len(first["all_predictions"]) == first["total_trials"] == 8
    assert second["all_predictions"] == first["all_predictions"]
    assert first["all_predictions"][:3] == first["predictions"]
    assert sum(first["total_label_frequency"].values()) == pytest.approx(8 * 30 / 60)

    full = client.post("/predict", json={"file_path": str(recording_file)}).json()
    assert full["predictions"][:3] == first["predictions"]
    assert full["predictions"][3:6] == second["predictions"]


def test_predict_rejects_page_beyond_end(client, recording_file):
    response = client.post(
        "/predict", params={"page": 9, "page_size": 2}, json={"file_path": str(recording_file)}
    )
    assert response.status_code == 400
    assert "Page" in response.json()["detail"]


def test_predict_rejects_invalid_page_parameters(client, recording_file):
    response = client.post(
        "/predict", params={"page": 0}, json={"file_path": str(recording_file)}
    )
    assert response.status_code == 400


def test_predict_missing_file_returns_404(client):
    response = client.post("/predict", json={"file_path": "C:/does/not/exist.npy"})
    assert response.status_code == 404


def test_predict_unsupported_type_returns_415(client, tmp_path):
    path = tmp_path / "signal.txt"
    path.write_text("nope", encoding="utf-8")
    response = client.post("/predict", json={"file_path": str(path)})
    assert response.status_code == 415


def test_predict_upload_matches_path_prediction(client, recording_file):
    path_body = client.post("/predict", json={"file_path": str(recording_file)}).json()
    response = client.post(
        "/predict-upload",
        files={"file": ("recording.npy", recording_file.read_bytes(), "application/octet-stream")},
    )
    assert response.status_code == 200
    upload_body = response.json()
    assert upload_body["predictions"] == path_body["predictions"]
    assert upload_body["model_version"] == path_body["model_version"]


def test_predict_upload_empty_file_returns_400(client):
    response = client.post("/predict-upload", files={"file": ("empty.npy", b"", "application/octet-stream")})
    assert response.status_code == 400


def test_predict_upload_rejects_oversized_file(client, monkeypatch):
    monkeypatch.setenv("ML_MAX_UPLOAD_MB", "0.001")  # 1 KiB
    response = client.post(
        "/predict-upload",
        files={"file": ("big.npy", b"x" * 4096, "application/octet-stream")},
    )
    assert response.status_code == 413
    assert "ML_MAX_UPLOAD_MB" in response.json()["detail"]


def test_predict_upload_corrupt_file_returns_400(client):
    response = client.post(
        "/predict-upload", files={"file": ("bad.npy", b"not numpy", "application/octet-stream")}
    )
    assert response.status_code == 400


def test_predict_upload_rejects_public_pt_bundle(client, tmp_path):
    path = make_bundle(
        tmp_path / "bundle.pt",
        make_epochs(np.random.default_rng(22), count=5),
        np.array([0, 1, 2, 3, 4]),
    )
    response = client.post(
        "/predict-upload", files={"file": ("bundle.pt", path.read_bytes(), "application/octet-stream")}
    )
    assert response.status_code == 415
    assert ".sseeg" in response.json()["detail"]


def test_explain_contract(client, recording_file):
    response = client.post(
        "/explain", json={"file_path": str(recording_file), "epoch_index": 3}
    )
    assert response.status_code == 200
    body = response.json()
    assert body["epoch_index"] == 3
    assert body["predicted_stage"]
    assert 0.0 <= body["probability"] <= 1.0
    assert body["context_epochs"] >= 1
    assert len(body["importance"]) == body["context_epochs"]
    assert sum(body["importance"]) == pytest.approx(1.0, abs=1e-4)
    assert body["model_version"]


def test_explain_out_of_range_returns_400(client, recording_file):
    response = client.post(
        "/explain", json={"file_path": str(recording_file), "epoch_index": 999}
    )
    assert response.status_code == 400


def test_generate_sleep_report_falls_back(client):
    response = client.post(
        "/generate_sleep_report", json={"predictions": [0, 1, 2, 2, 4, 4, 3, 2]}
    )
    assert response.status_code == 200
    body = response.json()
    assert body["source"] == "fallback"
    assert body["sleep_report"].strip()
    assert "estimated" in body["sleep_report"].lower()


def test_generate_sleep_report_rejects_empty_predictions(client):
    response = client.post("/generate_sleep_report", json={"predictions": []})
    assert response.status_code == 400


def test_predict_validates_body(client):
    response = client.post("/predict", json={"nope": "x"})
    assert response.status_code == 422


def test_predict_upload_trusted_pt_with_internal_token(client, tmp_path, monkeypatch):
    monkeypatch.setenv("ML_AUTH_MODE", "token")
    monkeypatch.setenv("ML_INTERNAL_TOKEN", "s3cret")
    monkeypatch.setenv("ML_TRUSTED_MODE", "true")
    monkeypatch.setenv("ML_ALLOW_LEGACY_PICKLE", "true")
    path = make_bundle(
        tmp_path / "trusted.pt",
        make_epochs(np.random.default_rng(23), count=5),
        np.array([0, 1, 2, 3, 4]),
    )
    response = client.post(
        "/predict-upload",
        headers={"X-Internal-Token": "s3cret"},
        files={"file": ("trusted.pt", path.read_bytes(), "application/octet-stream")},
    )
    assert response.status_code == 200
    assert response.json()["total_trials"] == 5


def test_user_jwt_cannot_supply_server_path(client, recording_file, monkeypatch):
    monkeypatch.setenv("ML_AUTH_MODE", "jwt")
    monkeypatch.setenv("JWT_SECRET", "jwt-secret")
    token = jwt.encode(
        {"sub": "user-1", "iss": "sleepsense", "exp": int(time.time()) + 600},
        jwt_signing_key("jwt-secret"),
        algorithm="HS256",
    )
    response = client.post(
        "/predict",
        json={"file_path": str(recording_file)},
        headers={"Authorization": f"Bearer {token}"},
    )
    assert response.status_code == 403
    assert "file path" in response.json()["detail"].lower()


def test_path_input_can_be_disabled(client, recording_file, monkeypatch):
    monkeypatch.setenv("ML_ALLOW_PATH_INPUT", "false")
    response = client.post("/predict", json={"file_path": str(recording_file)})
    assert response.status_code == 403
