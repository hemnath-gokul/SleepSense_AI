"""Minimal EDF/EDF+ reader.

Supports the common single- or multi-channel European Data Format written by
consumer EEG devices. Only the fields needed to recover a physical signal are
parsed; annotations are ignored. Keeping this local avoids a heavy ``mne`` or
compiled ``pyedflib`` dependency in the runtime image.
"""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

import numpy as np

from .limits import LimitError

DEFAULT_MAX_BYTES = 64 * 1024 * 1024
DEFAULT_MAX_SECONDS = 24 * 60 * 60


@dataclass(frozen=True)
class EdfLimits:
    max_bytes: int = DEFAULT_MAX_BYTES
    max_seconds: int = DEFAULT_MAX_SECONDS
    max_signals: int = 64
    max_records: int = 100_000
    max_samples_per_record: int = 200_000
    max_header_bytes: int = 10 * 1024 * 1024


@dataclass(frozen=True)
class EdfSignal:
    signal: np.ndarray
    sample_rate: float
    label: str


def _parse_int(value: bytes, default: int = 0) -> int:
    text = value.decode("ascii", errors="ignore").strip()
    try:
        return int(float(text))
    except ValueError:
        return default


def _parse_float(value: bytes, default: float = 0.0) -> float:
    text = value.decode("ascii", errors="ignore").strip()
    try:
        return float(text)
    except ValueError:
        return default


def _choose_channel(labels: list[str], channel: int | None) -> int:
    if channel is not None:
        if not 0 <= channel < len(labels):
            raise ValueError(f"channel {channel} out of range (0-{len(labels) - 1})")
        return channel
    signals = [i for i, label in enumerate(labels) if "annotation" not in label.lower()]
    if not signals:
        raise ValueError("this EDF file contains only annotations, not an EEG signal")
    for index in signals:
        if "eeg" in labels[index].lower():
            return index
    return signals[0]


def read_edf(
    path: str | Path,
    channel: int | None = None,
    limits: EdfLimits | None = None,
) -> EdfSignal:
    """Read one channel from an EDF/EDF+ file.

    ``channel`` is a zero-based index; by default the first channel whose label
    contains ``EEG`` is used, falling back to channel 0.
    """

    active = limits or EdfLimits()
    source = Path(path)
    try:
        size = source.stat().st_size
    except OSError as error:
        raise ValueError("could not read the EDF file") from error
    if size > active.max_bytes:
        raise LimitError(
            f"EEG file exceeds ML_MAX_UPLOAD_MB ({max(active.max_bytes // (1024 * 1024), 1)} MB)"
        )
    return read_edf_bytes(source.read_bytes(), channel=channel, limits=active)


def read_edf_bytes(
    data: bytes,
    channel: int | None = None,
    limits: EdfLimits | None = None,
) -> EdfSignal:
    """Read one channel from in-memory EDF/EDF+ bytes."""

    active = limits or EdfLimits()
    if len(data) > active.max_bytes:
        raise LimitError(
            f"EEG file exceeds ML_MAX_UPLOAD_MB ({max(active.max_bytes // (1024 * 1024), 1)} MB)"
        )
    if len(data) < 256 or not data.startswith(b"0"):
        raise ValueError("not an EDF file")

    header_bytes = _parse_int(data[184:192])
    record_count = _parse_int(data[236:244])
    record_duration = _parse_float(data[244:252], default=1.0)
    signal_count = _parse_int(data[252:256])
    if signal_count <= 0:
        raise ValueError("corrupt EDF header")
    if signal_count > active.max_signals:
        raise LimitError(f"EDF signal count exceeds the limit of {active.max_signals}")
    if record_count > active.max_records:
        raise LimitError(f"EDF record count exceeds the limit of {active.max_records}")
    if record_duration <= 0 or record_duration > active.max_seconds:
        raise ValueError("invalid EDF record duration")
    if header_bytes > active.max_header_bytes:
        raise ValueError("EDF header is too large")

    offset = 256

    def section(width: int) -> list[bytes]:
        nonlocal offset
        start = offset
        offset += signal_count * width
        if offset > len(data):
            raise ValueError("truncated EDF header")
        return [data[start + i * width : start + (i + 1) * width] for i in range(signal_count)]

    labels = [value.decode("ascii", errors="ignore").strip() for value in section(16)]
    _transducers = section(80)
    _dimensions = section(8)
    physical_min = [_parse_float(value) for value in section(8)]
    physical_max = [_parse_float(value) for value in section(8)]
    digital_min = [_parse_int(value) for value in section(8)]
    digital_max = [_parse_int(value) for value in section(8)]
    _prefilter = section(80)
    samples_per_record = [_parse_int(value) for value in section(8)]
    _reserved = section(32)

    expected_header = 256 * (signal_count + 1)
    header_bytes = header_bytes if header_bytes >= expected_header else expected_header
    if header_bytes > len(data):
        raise ValueError("corrupt EDF header size")

    index = _choose_channel(labels, channel)
    per_record = samples_per_record[index]
    if per_record <= 0 or record_duration <= 0:
        raise ValueError("invalid EDF channel layout")
    if per_record > active.max_samples_per_record:
        raise LimitError(
            f"EDF samples per record exceed the limit of {active.max_samples_per_record}"
        )

    record_size_samples = sum(samples_per_record)
    if record_size_samples <= 0:
        raise ValueError("invalid EDF channel layout")
    total_records = record_count if record_count > 0 else (len(data) - header_bytes) // (
        record_size_samples * 2
    )
    record_bytes = record_size_samples * 2
    available = (len(data) - header_bytes) // record_bytes
    total_records = min(total_records, available)
    if total_records <= 0:
        raise ValueError("EDF file has no data records")
    if total_records > active.max_records:
        raise LimitError(f"EDF record count exceeds the limit of {active.max_records}")
    if total_records * record_duration > active.max_seconds:
        raise LimitError("recording exceeds ML_MAX_RECORDING_HOURS")

    raw = np.frombuffer(
        data,
        dtype="<i2",
        count=total_records * record_size_samples,
        offset=header_bytes,
    ).reshape(total_records, record_size_samples)
    # Channels may have different sampling rates, so locate this one by offset.
    start = sum(samples_per_record[:index])
    digital = raw[:, start : start + per_record].reshape(-1).astype(np.float64)

    dmin, dmax = digital_min[index], digital_max[index]
    pmin, pmax = physical_min[index], physical_max[index]
    if dmax == dmin:
        signal = np.zeros_like(digital, dtype=np.float32)
    else:
        signal = ((digital - dmin) * (pmax - pmin) / (dmax - dmin) + pmin).astype(np.float32)

    sample_rate = per_record / record_duration
    return EdfSignal(signal=signal, sample_rate=sample_rate, label=labels[index])


def write_edf(
    path: str | Path,
    signal_1d: np.ndarray,
    sample_rate: int,
    label: str = "EEG",
    record_duration: int = 1,
) -> None:
    """Write a single-channel EDF file. Used by tests and sample generation."""

    values = np.asarray(signal_1d, dtype=np.float64)
    per_record = int(round(sample_rate * record_duration))
    if per_record <= 0:
        raise ValueError("sample_rate * record_duration must be positive")
    pad = (-len(values)) % per_record
    if pad:
        values = np.concatenate([values, np.zeros(pad, dtype=np.float64)])
    records = len(values) // per_record
    digital = np.round(values).astype("<i2").reshape(records, per_record)

    def field(text: str, width: int) -> bytes:
        return text.encode("ascii")[:width].ljust(width, b" ")

    def number(value: object, width: int) -> bytes:
        return str(value).ljust(width, " ").encode("ascii")

    header = bytearray()
    header += field("0", 8)
    header += field("SleepSense test", 80)
    header += field("Synthetic recording", 80)
    header += field("01.01.26", 8)
    header += field("00.00.00", 8)
    header += number(256 * 2, 8)
    header += field("", 44)
    header += number(records, 8)
    header += number(record_duration, 8)
    header += number(1, 4)
    header += field(label, 16)
    header += field("AgAgCl", 80)
    header += field("uV", 8)
    header += number("-32768", 8)
    header += number("32767", 8)
    header += number("-32768", 8)
    header += number("32767", 8)
    header += field("none", 80)
    header += number(per_record, 8)
    header += field("", 32)
    if len(header) != 512:
        raise AssertionError(f"unexpected EDF header length {len(header)}")

    Path(path).write_bytes(bytes(header) + digital.tobytes())
