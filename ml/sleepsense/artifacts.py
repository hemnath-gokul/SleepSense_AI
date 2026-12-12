"""Versioned model artifact manifest and SHA-256 verification.

The deployment artifact is deliberately *not* committed. A small, reviewable
``manifest.json`` pins the expected file sizes and hashes so a fresh clone can
install the exact bytes and the runtime can refuse tampered or truncated files.
"""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import shutil
import tempfile
import urllib.request
from pathlib import Path
from typing import Any

MANIFEST_NAME = "manifest.json"
SCHEMA_VERSION = 2
_CHUNK = 1024 * 1024


class ArtifactError(RuntimeError):
    """Base class for artifact manifest/integrity failures."""


class ArtifactMissingError(ArtifactError):
    """A required artifact (or its manifest entry) is absent."""


class ArtifactIntegrityError(ArtifactError):
    """An artifact's size or SHA-256 does not match the manifest."""


def env_flag(name: str, default: bool) -> bool:
    raw = os.getenv(name)
    if raw is None or not raw.strip():
        return default
    return raw.strip().lower() in {"1", "true", "yes", "on"}


def verify_checksums() -> bool:
    """Hash every model file before loading it (disable only for debugging)."""

    return env_flag("ML_VERIFY_ARTIFACTS", True)


def require_manifest() -> bool:
    """Reject artifacts that are not pinned by the manifest (production)."""

    return env_flag("ML_REQUIRE_ARTIFACT_MANIFEST", False)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(_CHUNK), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_manifest(directory: Path) -> dict[str, Any] | None:
    path = directory / MANIFEST_NAME
    if not path.is_file():
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        raise ArtifactIntegrityError(f"{MANIFEST_NAME} is not valid JSON: {error}") from error
    if not isinstance(data, dict):
        raise ArtifactIntegrityError(f"{MANIFEST_NAME} must contain a JSON object")
    return data


def manifest_artifacts(manifest: dict[str, Any] | None) -> dict[str, dict[str, Any]]:
    """Normalise both ``{name: {sha256, size}}`` and ``{name: "sha256"}``."""

    if not manifest:
        return {}
    raw = manifest.get("artifacts")
    if not isinstance(raw, dict):
        return {}
    entries: dict[str, dict[str, Any]] = {}
    for name, value in raw.items():
        if not isinstance(name, str) or not name:
            continue
        if isinstance(value, str):
            entries[name] = {"sha256": value}
        elif isinstance(value, dict):
            entries[name] = dict(value)
    return entries


def expected_artifact(directory: Path, filename: str) -> dict[str, Any] | None:
    manifest = read_manifest(directory)
    return manifest_artifacts(manifest).get(filename)


def verify_artifact(
    path: Path,
    directory: Path,
    *,
    required: bool = True,
    name: str | None = None,
) -> str:
    """Verify ``path`` against the manifest; return its SHA-256.

    ``required`` is used for trained model files. Legacy checkpoints have no
    manifest entry and stay compatible unless ``ML_REQUIRE_ARTIFACT_MANIFEST``
    is enabled. ``name`` lets callers verify a temporary download against the
    final filename's manifest entry.
    """

    manifest_name = name or path.name
    if not path.is_file():
        raise ArtifactMissingError(f"Model artifact not found: {manifest_name}")

    manifest = read_manifest(directory)
    entry = manifest_artifacts(manifest).get(manifest_name)
    if entry is None:
        if required and require_manifest():
            raise ArtifactMissingError(
                f"{manifest_name} is not pinned in {MANIFEST_NAME}; run tools/build_manifest.py"
            )
        return ""

    if not verify_checksums():
        return ""

    expected_hash = str(entry.get("sha256") or "").strip().lower()
    expected_size = entry.get("size")
    if expected_size is not None:
        try:
            expected_size = int(expected_size)
        except (TypeError, ValueError):
            raise ArtifactIntegrityError(f"Invalid size for {manifest_name} in {MANIFEST_NAME}")
        if path.stat().st_size != expected_size:
            raise ArtifactIntegrityError(
                f"Size mismatch for {manifest_name}: expected {expected_size} bytes, "
                f"found {path.stat().st_size}"
            )

    actual = sha256_file(path)
    if expected_hash and not hmac.compare_digest(actual, expected_hash):
        raise ArtifactIntegrityError(
            f"SHA-256 mismatch for {manifest_name}: expected {expected_hash}, found {actual}"
        )
    return actual


def verify_directory(directory: Path) -> dict[str, Any]:
    """Verify every manifest entry and return a non-secret report."""

    manifest = read_manifest(directory)
    if manifest is None:
        raise ArtifactMissingError(f"No {MANIFEST_NAME} in {directory}")
    entries = manifest_artifacts(manifest)
    if not entries:
        raise ArtifactMissingError(f"{MANIFEST_NAME} does not list any artifacts")

    verified: dict[str, str] = {}
    for name in sorted(entries):
        path = directory / name
        verified[name] = verify_artifact(path, directory)
    return {
        "directory": str(directory),
        "active_version": manifest.get("active_version"),
        "schema_version": manifest.get("schema_version"),
        "verified": verified,
    }


def download_artifact(
    name: str,
    url: str,
    destination: Path,
    *,
    timeout: float = 60.0,
) -> None:
    """Download ``url`` atomically, then verify it against the manifest."""

    destination.parent.mkdir(parents=True, exist_ok=True)
    handle, temporary = tempfile.mkstemp(
        prefix=f".{name}.", suffix=".part", dir=str(destination.parent)
    )
    os.close(handle)
    temporary_path = Path(temporary)
    try:
        request = urllib.request.Request(url, headers={"User-Agent": "sleepsense-artifacts/2"})
        with urllib.request.urlopen(request, timeout=timeout) as response, temporary_path.open(
            "wb"
        ) as target:
            shutil.copyfileobj(response, target, length=_CHUNK)
        verify_artifact(temporary_path, destination.parent, name=name)
        os.replace(temporary_path, destination)
    except Exception:
        temporary_path.unlink(missing_ok=True)
        raise


def install_artifact(source: Path, destination: Path) -> None:
    """Copy an artifact from a local bundle and verify the destination bytes."""

    if not source.is_file():
        raise ArtifactMissingError(f"Artifact source not found: {source}")
    destination.parent.mkdir(parents=True, exist_ok=True)
    handle, temporary = tempfile.mkstemp(
        prefix=f".{destination.name}.", suffix=".part", dir=str(destination.parent)
    )
    os.close(handle)
    temporary_path = Path(temporary)
    try:
        shutil.copyfile(source, temporary_path)
        verify_artifact(temporary_path, destination.parent, name=destination.name)
        os.replace(temporary_path, destination)
    except Exception:
        temporary_path.unlink(missing_ok=True)
        raise


def write_manifest(
    directory: Path,
    files: list[Path],
    *,
    active_version: str,
    updated_at: str | None = None,
) -> dict[str, Any]:
    """Write a deterministic manifest for ``files`` (excluding the manifest)."""

    artifacts: dict[str, dict[str, Any]] = {}
    metadata = None
    for path in sorted(files, key=lambda item: item.name):
        if path.name == MANIFEST_NAME:
            continue
        if not path.is_file():
            raise ArtifactMissingError(f"Artifact not found: {path}")
        artifacts[path.name] = {
            "sha256": sha256_file(path),
            "size": path.stat().st_size,
        }
        if path.suffix.lower() == ".json" and path.stem == active_version:
            metadata = path.name

    manifest: dict[str, Any] = {
        "schema_version": SCHEMA_VERSION,
        "active_version": active_version,
        "artifacts": artifacts,
    }
    if metadata:
        manifest["metadata"] = metadata
    if updated_at:
        manifest["updated_at"] = updated_at

    (directory / MANIFEST_NAME).write_text(
        json.dumps(manifest, indent=2, sort_keys=True) + "\n", encoding="utf-8"
    )
    return manifest
