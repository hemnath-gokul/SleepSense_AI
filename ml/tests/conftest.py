"""Shared fixtures for the SleepSense test-suite."""

from __future__ import annotations

from dataclasses import replace
from pathlib import Path

import numpy as np
import pytest

from sleepsense.config import AppConfig, load_config


@pytest.fixture
def config(tmp_path: Path) -> AppConfig:
    """Default config with an isolated, empty artifacts directory."""

    base = load_config(Path("configs/does-not-exist.yaml"))
    return replace(base, artifacts_dir=tmp_path / "artifacts")


@pytest.fixture
def rng() -> np.random.Generator:
    return np.random.default_rng(20260101)
