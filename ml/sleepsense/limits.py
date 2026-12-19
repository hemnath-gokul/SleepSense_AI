"""Limits applied to untrusted EEG uploads and recordings.

The same limits are used by the HTTP layer, the safe-format reader, and the
EDF reader so a caller cannot bypass a check by switching formats. Values are
read from the environment on every call to keep tests and deployments simple.
"""

from __future__ import annotations

import os
from dataclasses import dataclass

DEFAULT_MAX_UPLOAD_MB = 64.0
DEFAULT_MAX_EPOCHS = 20_000
DEFAULT_MAX_RECORDING_HOURS = 24.0


class LimitError(ValueError):
    """Raised when an upload or recording exceeds a configured limit."""


def env_bool(name: str, default: bool = False) -> bool:
    raw = os.getenv(name)
    if raw is None or raw.strip() == "":
        return default
    return raw.strip().lower() in {"1", "true", "yes", "on"}


def env_float(name: str, default: float, minimum: float, maximum: float) -> float:
    try:
        value = float(os.getenv(name, str(default)))
    except (TypeError, ValueError):
        value = default
    return min(max(value, minimum), maximum)


def env_int(name: str, default: int, minimum: int, maximum: int) -> int:
    try:
        value = int(float(os.getenv(name, str(default))))
    except (TypeError, ValueError):
        value = default
    return min(max(value, minimum), maximum)


@dataclass(frozen=True)
class LoadLimits:
    max_bytes: int
    max_epochs: int
    max_seconds: int
    allow_pickle: bool

    @property
    def max_megabytes(self) -> int:
        return max(self.max_bytes // (1024 * 1024), 1)


def load_limits() -> LoadLimits:
    megabytes = env_float("ML_MAX_UPLOAD_MB", DEFAULT_MAX_UPLOAD_MB, 0.001, 1024.0)
    hours = env_float("ML_MAX_RECORDING_HOURS", DEFAULT_MAX_RECORDING_HOURS, 0.01, 168.0)
    return LoadLimits(
        max_bytes=max(int(megabytes * 1024 * 1024), 1),
        max_epochs=env_int("ML_MAX_EPOCHS", DEFAULT_MAX_EPOCHS, 1, 200_000),
        max_seconds=int(hours * 3600),
        allow_pickle=env_bool("ML_ALLOW_LEGACY_PICKLE", False),
    )
