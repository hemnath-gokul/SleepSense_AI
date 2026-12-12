"""Deterministic synthetic signals and bundles shared by the tests."""

from __future__ import annotations

from pathlib import Path

import numpy as np


def make_epochs(rng: np.random.Generator, count: int = 24, samples: int = 3000) -> np.ndarray:
    """Multi-band synthetic EEG epochs with a 1 s absolute time base."""

    t = np.arange(samples) / 1000.0
    bands = ((1.0, 2.0), (5.0, 1.0), (10.0, 0.6), (14.0, 0.4), (22.0, 0.2))
    rows = []
    for index in range(count):
        wave = sum(
            amplitude * np.sin(2 * np.pi * frequency * t + index)
            for frequency, amplitude in bands
        )
        rows.append(wave + rng.normal(0.0, 0.5, samples))
    return np.asarray(rows, dtype=np.float32)


def make_bundle(
    path: Path,
    epochs: np.ndarray,
    labels: np.ndarray | None = None,
    *,
    torch_tensors: bool = False,
) -> Path:
    """Write a ``.pt`` bundle in the legacy ``{samples, labels}`` shape."""

    import torch

    payload: dict[str, object] = {"samples": epochs}
    if labels is not None:
        payload["labels"] = labels
    if torch_tensors:
        payload = {
            key: torch.as_tensor(value)
            for key, value in payload.items()
        }
    torch.save(payload, path)
    return path


def make_labelled_dataset(root: Path, count: int = 5, epochs: int = 40, seed: int = 5) -> list[Path]:
    """Create one labelled recording per file with all five stages present."""

    rng = np.random.default_rng(seed)
    paths: list[Path] = []
    for recording in range(count):
        samples = make_epochs(rng, count=epochs)
        labels = np.arange(epochs, dtype=np.int64) % 5
        path = make_bundle(root / f"recording-{recording}.pt", samples, labels)
        paths.append(path)
    return paths
