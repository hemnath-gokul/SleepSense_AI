"""Unit tests for load limits and environment parsing."""

from __future__ import annotations

import pytest

from sleepsense.limits import (
    LimitError,
    env_bool,
    env_float,
    env_int,
    load_limits,
)


def test_env_bool_parses_common_truthy_values(monkeypatch):
    for value in ("1", "true", "YES", "on"):
        monkeypatch.setenv("X_FLAG", value)
        assert env_bool("X_FLAG", False) is True
    for value in ("0", "false", "no", "off"):
        monkeypatch.setenv("X_FLAG", value)
        assert env_bool("X_FLAG", True) is False
    # An empty value is treated as unset and falls back to the default.
    monkeypatch.setenv("X_FLAG", "")
    assert env_bool("X_FLAG", True) is True
    assert env_bool("X_FLAG", False) is False


def test_env_float_and_int_clamp(monkeypatch):
    monkeypatch.setenv("X_FLOAT", "9999")
    assert env_float("X_FLOAT", 1.0, 0.0, 10.0) == 10.0
    monkeypatch.setenv("X_INT", "-5")
    assert env_int("X_INT", 3, 1, 10) == 1
    monkeypatch.setenv("X_INT", "not-a-number")
    assert env_int("X_INT", 3, 1, 10) == 3


def test_load_limits_defaults(monkeypatch):
    for name in (
        "ML_MAX_UPLOAD_MB",
        "ML_MAX_RECORDING_HOURS",
        "ML_MAX_EPOCHS",
        "ML_ALLOW_LEGACY_PICKLE",
    ):
        monkeypatch.delenv(name, raising=False)
    limits = load_limits()
    assert limits.max_bytes == 64 * 1024 * 1024
    assert limits.max_epochs == 20_000
    assert limits.max_seconds == 24 * 3600
    assert limits.allow_pickle is False


def test_load_limits_reads_environment(monkeypatch):
    monkeypatch.setenv("ML_MAX_UPLOAD_MB", "1")
    monkeypatch.setenv("ML_MAX_RECORDING_HOURS", "2")
    monkeypatch.setenv("ML_MAX_EPOCHS", "42")
    monkeypatch.setenv("ML_ALLOW_LEGACY_PICKLE", "true")
    limits = load_limits()
    assert limits.max_bytes == 1024 * 1024
    assert limits.max_seconds == 2 * 3600
    assert limits.max_epochs == 42
    assert limits.allow_pickle is True


def test_limit_error_is_a_value_error():
    assert issubclass(LimitError, ValueError)
