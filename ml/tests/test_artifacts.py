"""Artifact manifest, SHA-256 verification, and atomic installation."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from sleepsense.artifacts import (
    ArtifactIntegrityError,
    ArtifactMissingError,
    install_artifact,
    sha256_file,
    verify_artifact,
    verify_directory,
    write_manifest,
)


def _manifest(directory: Path, name: str = "temporal-v1.onnx") -> Path:
    directory.mkdir(parents=True, exist_ok=True)
    artifact = directory / name
    artifact.write_bytes(b"model-bytes")
    write_manifest(directory, [artifact], active_version="temporal-v1")
    return artifact


def test_build_and_verify_manifest(tmp_path):
    artifact = _manifest(tmp_path)
    manifest = json.loads((tmp_path / "manifest.json").read_text(encoding="utf-8"))

    assert manifest["schema_version"] == 2
    assert manifest["artifacts"][artifact.name]["size"] == len(b"model-bytes")
    assert manifest["artifacts"][artifact.name]["sha256"] == sha256_file(artifact)

    report = verify_directory(tmp_path)
    assert report["active_version"] == "temporal-v1"
    assert report["verified"][artifact.name] == sha256_file(artifact)


def test_tampered_artifact_is_rejected(tmp_path):
    artifact = _manifest(tmp_path)
    artifact.write_bytes(b"different")

    with pytest.raises(ArtifactIntegrityError, match="(Size|SHA-256) mismatch"):
        verify_artifact(artifact, tmp_path)


def test_missing_file_is_reported(tmp_path):
    _manifest(tmp_path)
    with pytest.raises(ArtifactMissingError, match="not found"):
        verify_artifact(tmp_path / "missing.onnx", tmp_path)


def test_install_verifies_before_replacing(tmp_path):
    source = tmp_path / "bundle"
    source.mkdir()
    _manifest(tmp_path / "artifacts", name="temporal-v1.onnx")
    (source / "temporal-v1.onnx").write_bytes(b"model-bytes")

    destination = tmp_path / "artifacts" / "temporal-v1.onnx"
    destination.unlink()
    install_artifact(source / "temporal-v1.onnx", destination)

    assert destination.read_bytes() == b"model-bytes"
    verify_artifact(destination, destination.parent)


def test_install_rejects_tampered_bundle(tmp_path):
    source = tmp_path / "bundle"
    source.mkdir()
    _manifest(tmp_path / "artifacts", name="temporal-v1.onnx")
    (source / "temporal-v1.onnx").write_bytes(b"tampered")

    destination = tmp_path / "artifacts" / "temporal-v1.onnx"
    destination.unlink()
    with pytest.raises(ArtifactIntegrityError):
        install_artifact(source / "temporal-v1.onnx", destination)
    assert not destination.exists()


def test_require_manifest_flag_rejects_unpinned_file(tmp_path, monkeypatch):
    artifact = _manifest(tmp_path)
    (tmp_path / "manifest.json").unlink()
    monkeypatch.setenv("ML_REQUIRE_ARTIFACT_MANIFEST", "true")

    with pytest.raises(ArtifactMissingError, match="not pinned"):
        verify_artifact(artifact, tmp_path)
