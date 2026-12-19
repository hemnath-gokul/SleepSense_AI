"""SleepSense EEG container (``.sseeg``) version 1.

The format is deliberately boring: a magic string, a small JSON header, and
raw little-endian float32 samples. It contains no pickle, no object arrays, and
no executable content, so it is safe to accept from an untrusted upload. Every
field is validated before any array is materialised.

Layout::

    b"SSEEGv1\\n"          8 bytes magic
    uint32 little-endian   header length (max 64 KiB)
    UTF-8 JSON             exact schema below
    float32 little-endian  shape[0] * shape[1] samples, C order

Header::

    {
      "format": "sleepsense-eeg",
      "version": 1,
      "sample_rate_hz": 1000,
      "epoch_samples": 3000,
      "channels": 1,
      "dtype": "float32",
      "shape": [epochs, 3000]
    }

`sample_rate_hz` is a fixed v1 schema value, not the real rate: each epoch is 30
seconds at 100 Hz (see `labels.py`).
"""

from __future__ import annotations

import json
import struct
from dataclasses import dataclass
from pathlib import Path

import numpy as np

from .labels import EPOCH_SECONDS
from .limits import LimitError, LoadLimits, load_limits

MAGIC = b"SSEEGv1\n"
MAGIC_LENGTH = len(MAGIC)
HEADER_LIMIT = 64 * 1024
FORMAT_NAME = "sleepsense-eeg"
VERSION = 1
SAMPLE_RATE_HZ = 1000
EPOCH_SAMPLES = 3000
CHANNELS = 1
DTYPE = "float32"
MAX_AMPLITUDE = 1_000_000.0

HEADER_KEYS = {
    "format",
    "version",
    "sample_rate_hz",
    "epoch_samples",
    "channels",
    "dtype",
    "shape",
}


class SafeFormatError(ValueError):
    """Raised when a ``.sseeg`` payload violates the v1 schema."""


@dataclass(frozen=True)
class SafeEeg:
    samples: np.ndarray
    sample_rate_hz: int
    epoch_samples: int
    channels: int


def _as_matrix(samples: np.ndarray) -> np.ndarray:
    array = np.asarray(samples)
    if array.ndim == 3 and array.shape[-1] == 1:
        array = array[..., 0]
    if array.ndim != 2:
        raise SafeFormatError(f"expected (epochs, samples), got {array.shape}")
    if array.shape[1] != EPOCH_SAMPLES:
        raise SafeFormatError(
            f"expected {EPOCH_SAMPLES} samples per epoch, got {array.shape[1]}"
        )
    if array.shape[0] < 1:
        raise SafeFormatError("recording must contain at least one epoch")
    if not np.isfinite(array).all():
        raise SafeFormatError("samples contain NaN or infinity")
    if float(np.max(np.abs(array))) > MAX_AMPLITUDE:
        raise SafeFormatError("samples exceed the supported amplitude range")
    return np.ascontiguousarray(array, dtype="<f4")


def encode_sseeg(samples: np.ndarray) -> bytes:
    """Encode epochs into the ``.sseeg`` v1 byte representation."""

    matrix = _as_matrix(samples)
    header = {
        "format": FORMAT_NAME,
        "version": VERSION,
        "sample_rate_hz": SAMPLE_RATE_HZ,
        "epoch_samples": EPOCH_SAMPLES,
        "channels": CHANNELS,
        "dtype": DTYPE,
        "shape": [int(matrix.shape[0]), int(matrix.shape[1])],
    }
    header_bytes = json.dumps(header, separators=(",", ":"), sort_keys=True).encode("utf-8")
    if len(header_bytes) > HEADER_LIMIT:
        raise SafeFormatError("header is too large")
    payload = matrix.astype("<f4", copy=False).tobytes(order="C")
    return MAGIC + struct.pack("<I", len(header_bytes)) + header_bytes + payload


def write_sseeg(path: str | Path, samples: np.ndarray) -> Path:
    """Write epochs to a ``.sseeg`` file and return the path."""

    destination = Path(path)
    destination.write_bytes(encode_sseeg(samples))
    return destination


def _require_int(header: dict[str, object], key: str, expected: int | None = None) -> int:
    value = header.get(key)
    if isinstance(value, bool) or not isinstance(value, int):
        raise SafeFormatError(f"header.{key} must be an integer")
    if expected is not None and value != expected:
        raise SafeFormatError(f"header.{key} must be {expected}")
    return value


def decode_sseeg(data: bytes, limits: LoadLimits | None = None) -> SafeEeg:
    """Decode and strictly validate a ``.sseeg`` payload."""

    active = limits or load_limits()
    if len(data) > active.max_bytes:
        raise LimitError(
            f"EEG file exceeds ML_MAX_UPLOAD_MB ({active.max_megabytes} MB)"
        )
    if len(data) < MAGIC_LENGTH + 4 or not data.startswith(MAGIC):
        raise SafeFormatError("not a SleepSense .sseeg file")
    if data[MAGIC_LENGTH : MAGIC_LENGTH + 4] == b"":
        raise SafeFormatError("missing .sseeg header length")

    header_length = struct.unpack("<I", data[MAGIC_LENGTH : MAGIC_LENGTH + 4])[0]
    if header_length == 0 or header_length > HEADER_LIMIT:
        raise SafeFormatError("invalid .sseeg header length")
    header_start = MAGIC_LENGTH + 4
    header_end = header_start + header_length
    if header_end > len(data):
        raise SafeFormatError("truncated .sseeg header")

    try:
        header = json.loads(data[header_start:header_end].decode("utf-8"))
    except (UnicodeDecodeError, ValueError) as error:
        raise SafeFormatError("invalid .sseeg header JSON") from error
    if not isinstance(header, dict):
        raise SafeFormatError("header must be a JSON object")
    if set(header) != HEADER_KEYS:
        unexpected = sorted(set(header) - HEADER_KEYS)
        missing = sorted(HEADER_KEYS - set(header))
        raise SafeFormatError(
            f"header keys do not match the v1 schema (missing={missing}, unexpected={unexpected})"
        )

    if header.get("format") != FORMAT_NAME:
        raise SafeFormatError("unsupported .sseeg format name")
    _require_int(header, "version", VERSION)
    _require_int(header, "sample_rate_hz", SAMPLE_RATE_HZ)
    _require_int(header, "epoch_samples", EPOCH_SAMPLES)
    _require_int(header, "channels", CHANNELS)
    if header.get("dtype") != DTYPE:
        raise SafeFormatError(f"header.dtype must be {DTYPE}")

    shape = header.get("shape")
    if (
        not isinstance(shape, list)
        or len(shape) != 2
        or any(isinstance(value, bool) or not isinstance(value, int) for value in shape)
    ):
        raise SafeFormatError("header.shape must be a list of two integers")
    epochs, samples_per_epoch = shape
    if samples_per_epoch != EPOCH_SAMPLES:
        raise SafeFormatError(f"header.shape[1] must be {EPOCH_SAMPLES}")
    if epochs < 1 or epochs > active.max_epochs:
        raise SafeFormatError(
            f"header.shape[0] must be between 1 and {active.max_epochs}"
        )
    if epochs * EPOCH_SECONDS > active.max_seconds:
        raise LimitError("recording exceeds ML_MAX_RECORDING_HOURS")

    payload = data[header_end:]
    expected_bytes = epochs * samples_per_epoch * 4
    if len(payload) != expected_bytes:
        raise SafeFormatError(
            f"payload is {len(payload)} bytes, expected exactly {expected_bytes}"
        )

    array = np.frombuffer(payload, dtype="<f4").reshape(epochs, samples_per_epoch)
    if not np.isfinite(array).all():
        raise SafeFormatError("samples contain NaN or infinity")
    if float(np.max(np.abs(array))) > MAX_AMPLITUDE:
        raise SafeFormatError("samples exceed the supported amplitude range")

    return SafeEeg(
        samples=np.array(array, dtype=np.float32, copy=True),
        sample_rate_hz=SAMPLE_RATE_HZ,
        epoch_samples=EPOCH_SAMPLES,
        channels=CHANNELS,
    )


def read_sseeg(path: str | Path, limits: LoadLimits | None = None) -> SafeEeg:
    """Read a ``.sseeg`` file with a size check before loading it."""

    active = limits or load_limits()
    source = Path(path)
    try:
        size = source.stat().st_size
    except OSError as error:
        raise SafeFormatError("could not read the .sseeg file") from error
    if size > active.max_bytes:
        raise LimitError(
            f"EEG file exceeds ML_MAX_UPLOAD_MB ({active.max_megabytes} MB)"
        )
    return decode_sseeg(source.read_bytes(), active)
