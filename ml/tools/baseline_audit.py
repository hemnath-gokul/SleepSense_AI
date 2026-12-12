"""Baseline audit of the local EEG recordings used for SleepSense training.

Reads the ``.pt`` bundles in ``backend/uploads`` (ignored by git), validates
their structure, de-duplicates identical recordings, and writes an aggregate
report to ``ml/audit/baseline-report.json``. No raw signal is persisted.

Usage:
    ml/myenv/Scripts/python.exe ml/tools/baseline_audit.py
"""

from __future__ import annotations

import argparse
import hashlib
import json
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

import numpy as np
import torch

STAGES = {0: "Wake", 1: "N1", 2: "N2", 3: "N3", 4: "REM"}
EXPECTED_TRIAL_LENGTH = 3000
REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_UPLOADS = REPO_ROOT / "backend" / "uploads"
DEFAULT_OUTPUT = Path(__file__).resolve().parents[1] / "audit" / "baseline-report.json"


def display_path(path: Path) -> str:
    """Repo-relative path so the committed report is portable."""

    try:
        return path.resolve().relative_to(REPO_ROOT).as_posix()
    except (ValueError, OSError):
        return path.name


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def as_array(value: object) -> np.ndarray | None:
    if isinstance(value, torch.Tensor):
        return value.detach().cpu().numpy()
    if isinstance(value, np.ndarray):
        return value
    return None


def label_counts(labels: np.ndarray) -> dict[str, int]:
    counts = Counter(int(value) for value in labels.reshape(-1).tolist())
    return {STAGES.get(stage, f"unknown({stage})"): counts.get(stage, 0) for stage in STAGES}


def audit_file(path: Path, digest: str) -> dict[str, object]:
    bundle = torch.load(path, map_location="cpu", weights_only=False)
    if not isinstance(bundle, dict):
        raise ValueError(f"{path.name}: expected a dict, found {type(bundle)!r}")

    samples = as_array(bundle.get("samples"))
    labels = as_array(bundle.get("labels"))
    if samples is None or labels is None:
        raise ValueError(f"{path.name}: samples/labels must be arrays or tensors")

    problems: list[str] = []
    if samples.ndim != 3 or samples.shape[1:] != (EXPECTED_TRIAL_LENGTH, 1):
        problems.append(f"samples shape {tuple(samples.shape)} is not (trials, {EXPECTED_TRIAL_LENGTH}, 1)")
    if labels.ndim not in (1, 2):
        problems.append(f"labels shape {tuple(labels.shape)} is not (trials,)")
    if samples.shape[0] != labels.shape[0]:
        problems.append("samples and labels disagree on trial count")
    if not np.isfinite(samples).all():
        problems.append("samples contain NaN or infinite values")
    if samples.dtype != np.float32:
        problems.append(f"samples dtype is {samples.dtype}, expected float32")

    flat = samples.reshape(samples.shape[0], -1) if samples.ndim == 3 else samples.reshape(-1)
    return {
        "file": path.name,
        "sha256": digest,
        "bytes": path.stat().st_size,
        "trials": int(labels.shape[0]),
        "sample_shape": list(samples.shape),
        "labels_shape": list(labels.shape),
        "sample_dtype": str(samples.dtype),
        "label_dtype": str(labels.dtype),
        "label_counts": label_counts(labels),
        "duration_minutes": round(float(labels.size) * 30 / 60, 2),
        "amplitude": {
            "min": round(float(flat.min()), 4),
            "max": round(float(flat.max()), 4),
            "mean": round(float(flat.mean()), 4),
            "std": round(float(flat.std()), 4),
        },
        "problems": problems,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--uploads", type=Path, default=DEFAULT_UPLOADS)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    args = parser.parse_args()

    paths = sorted(args.uploads.glob("*.pt"))
    if not paths:
        raise SystemExit(f"No .pt recordings found in {args.uploads}")

    files = [audit_file(path, sha256(path)) for path in paths]

    by_digest: dict[str, list[str]] = {}
    for entry in files:
        by_digest.setdefault(str(entry["sha256"]), []).append(str(entry["file"]))
    duplicate_groups = {digest: names for digest, names in by_digest.items() if len(names) > 1}

    unique_names = {names[0] for names in by_digest.values()}
    unique_files = [entry for entry in files if entry["file"] in unique_names]
    total_epochs = sum(int(entry["trials"]) for entry in unique_files)
    stage_totals: Counter[str] = Counter()
    for entry in unique_files:
        stage_totals.update(entry["label_counts"])

    report = {
        "generated_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "uploads_dir": display_path(args.uploads),
        "recording_files": len(files),
        "unique_recordings": len(unique_files),
        "unique_epochs": total_epochs,
        "unique_duration_hours": round(total_epochs * 30 / 3600, 2),
        "exact_duplicate_groups": duplicate_groups,
        "stage_counts": dict(stage_totals),
        "stage_percentages": {
            stage: round(count * 100.0 / total_epochs, 2) if total_epochs else 0.0
            for stage, count in stage_totals.items()
        },
        "files": files,
        "issues": [
            f"{entry['file']}: {problem}"
            for entry in files
            for problem in entry["problems"]
        ],
    }

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    print(json.dumps({key: report[key] for key in (
        "recording_files",
        "unique_recordings",
        "unique_epochs",
        "unique_duration_hours",
        "stage_counts",
        "stage_percentages",
        "exact_duplicate_groups",
        "issues",
    )}, indent=2))
    print(f"wrote {args.output}")


if __name__ == "__main__":
    main()
