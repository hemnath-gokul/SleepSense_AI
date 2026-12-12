"""Authentication, path confinement, and inference guard tests."""

from __future__ import annotations

import asyncio
import hashlib
import time
from pathlib import Path

import jwt
import numpy as np
import pytest
from fastapi.testclient import TestClient

import api
from sleepsense.security import (
    InferenceBusy,
    InferenceGuard,
    InferenceTimeout,
    RateLimiter,
    SecurityError,
    authenticate,
    jwt_signing_key,
    resolve_recording_path,
)


@pytest.fixture
def secure_client(monkeypatch):
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)
    # Auth tests intentionally send several unauthenticated requests; a low
    # shared bucket would turn the expected 401/403 into a 429.
    monkeypatch.setenv("ML_RATE_LIMIT_PER_MINUTE", "10000")
    with TestClient(api.app) as client:
        yield client


def _report(client: TestClient, headers: dict[str, str] | None = None):
    return client.post(
        "/generate_sleep_report",
        json={"predictions": [0, 1, 2, 3, 4]},
        headers=headers or {},
    )


def test_token_mode_requires_and_accepts_internal_token(secure_client, monkeypatch):
    monkeypatch.setenv("ML_AUTH_MODE", "token")
    monkeypatch.setenv("ML_INTERNAL_TOKEN", "s3cret")

    assert _report(secure_client).status_code == 401
    assert _report(secure_client, {"X-Internal-Token": "wrong"}).status_code == 401
    assert _report(secure_client, {"X-Internal-Token": "s3cret"}).status_code == 200


def test_token_mode_rejects_bearer_token(secure_client, monkeypatch):
    monkeypatch.setenv("ML_AUTH_MODE", "token")
    monkeypatch.setenv("ML_INTERNAL_TOKEN", "s3cret")
    token = jwt.encode(
        {"sub": "u1", "iss": "sleepsense", "exp": int(time.time()) + 600},
        "secret",
        algorithm="HS256",
    )
    assert _report(secure_client, {"Authorization": f"Bearer {token}"}).status_code == 401


def test_jwt_mode_requires_valid_signature_and_claims(secure_client, monkeypatch):
    monkeypatch.setenv("ML_AUTH_MODE", "jwt")
    monkeypatch.setenv("JWT_SECRET", "jwt-secret")
    monkeypatch.setenv("JWT_ISSUER", "sleepsense")

    assert _report(secure_client).status_code == 401

    good = jwt.encode(
        {"sub": "u1", "iss": "sleepsense", "exp": int(time.time()) + 600},
        jwt_signing_key("jwt-secret"),
        algorithm="HS256",
    )
    assert _report(secure_client, {"Authorization": f"Bearer {good}"}).status_code == 200

    bad = jwt.encode(
        {"sub": "u1", "iss": "sleepsense", "exp": int(time.time()) + 600},
        jwt_signing_key("different-secret"),
        algorithm="HS256",
    )
    assert _report(secure_client, {"Authorization": f"Bearer {bad}"}).status_code == 401

    expired = jwt.encode(
        {"sub": "u1", "iss": "sleepsense", "exp": int(time.time()) - 60},
        jwt_signing_key("jwt-secret"),
        algorithm="HS256",
    )
    assert _report(secure_client, {"Authorization": f"Bearer {expired}"}).status_code == 401


def test_signing_key_matches_the_java_backend():
    # SHA-256("jwt-secret"); JwtConfig.java derives the same 256-bit key.
    assert jwt_signing_key("jwt-secret") == hashlib.sha256(b"jwt-secret").digest()


def test_jwt_mode_rejects_internal_token(secure_client, monkeypatch):
    monkeypatch.setenv("ML_AUTH_MODE", "jwt")
    monkeypatch.setenv("JWT_SECRET", "jwt-secret")
    monkeypatch.setenv("ML_INTERNAL_TOKEN", "s3cret")
    assert _report(secure_client, {"X-Internal-Token": "s3cret"}).status_code == 401


def _write_npy(path: Path, epochs: int = 2) -> None:
    np.save(path, np.zeros((epochs, 3000), dtype=np.float32))


def test_resolve_path_accepts_file_inside_root(tmp_path, monkeypatch):
    root = tmp_path / "root"
    root.mkdir()
    inside = root / "night.npy"
    _write_npy(inside)
    monkeypatch.setenv("ML_UPLOAD_ROOT", str(root))
    resolved = resolve_recording_path(str(inside))
    assert resolved == inside.resolve()


def test_resolve_path_rejects_outside_root(tmp_path, monkeypatch):
    root = tmp_path / "root"
    root.mkdir()
    outside = tmp_path / "outside.npy"
    _write_npy(outside)
    monkeypatch.setenv("ML_UPLOAD_ROOT", str(root))
    with pytest.raises(SecurityError) as error:
        resolve_recording_path(str(outside))
    assert error.value.status_code == 403


def test_resolve_path_rejects_dotdot_escape(tmp_path, monkeypatch):
    root = tmp_path / "root"
    root.mkdir()
    outside = tmp_path / "outside.npy"
    _write_npy(outside)
    monkeypatch.setenv("ML_UPLOAD_ROOT", str(root))
    with pytest.raises(SecurityError) as error:
        resolve_recording_path(str(root / ".." / "outside.npy"))
    assert error.value.status_code == 403


def test_resolve_path_rejects_symlink(tmp_path, monkeypatch):
    root = tmp_path / "root"
    root.mkdir()
    target = root / "real.npy"
    _write_npy(target)
    link = root / "link.npy"
    try:
        link.symlink_to(target)
    except (OSError, NotImplementedError):
        pytest.skip("symlinks are not available in this environment")
    monkeypatch.setenv("ML_UPLOAD_ROOT", str(root))
    with pytest.raises(SecurityError) as error:
        resolve_recording_path(str(link))
    assert error.value.status_code == 403


def test_resolve_path_rejects_unsupported_extension(tmp_path, monkeypatch):
    root = tmp_path / "root"
    root.mkdir()
    path = root / "notes.txt"
    path.write_text("hello", encoding="utf-8")
    monkeypatch.setenv("ML_UPLOAD_ROOT", str(root))
    with pytest.raises(SecurityError) as error:
        resolve_recording_path(str(path))
    assert error.value.status_code == 415


def test_resolve_path_rejects_oversized_file(tmp_path, monkeypatch):
    root = tmp_path / "root"
    root.mkdir()
    path = root / "big.npy"
    path.write_bytes(b"x" * 4096)
    monkeypatch.setenv("ML_UPLOAD_ROOT", str(root))
    monkeypatch.setenv("ML_MAX_UPLOAD_MB", "0.001")
    with pytest.raises(SecurityError) as error:
        resolve_recording_path(str(path))
    assert error.value.status_code == 413


def test_resolve_path_missing_file_is_404(tmp_path, monkeypatch):
    root = tmp_path / "root"
    root.mkdir()
    monkeypatch.setenv("ML_UPLOAD_ROOT", str(root))
    with pytest.raises(SecurityError) as error:
        resolve_recording_path(str(root / "missing.npy"))
    assert error.value.status_code == 404


def test_rate_limiter_allows_then_blocks():
    limiter = RateLimiter(2)
    assert limiter.allow("a")
    assert limiter.allow("a")
    assert not limiter.allow("a")
    assert limiter.allow("b")


def test_rate_limiter_zero_disables():
    limiter = RateLimiter(0)
    for _ in range(100):
        assert limiter.allow("a")


def test_inference_guard_reports_busy():
    guard = InferenceGuard(timeout_seconds=0.05, max_concurrent=1)
    assert guard._semaphore.acquire(timeout=0)
    try:
        with pytest.raises(InferenceBusy):
            asyncio.run(guard.run(lambda: None))
    finally:
        guard._semaphore.release()


def test_inference_guard_times_out():
    guard = InferenceGuard(timeout_seconds=0.01, max_concurrent=1)
    with pytest.raises(InferenceTimeout):
        asyncio.run(guard.run(time.sleep, 2.0))
