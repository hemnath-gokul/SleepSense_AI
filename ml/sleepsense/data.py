"""Recording discovery, loading, and temporal windowing.

Recordings are deduplicated by SHA-256 so copies of the same overnight upload
cannot leak across training folds.

Only the safe ``.sseeg``/``.npy``/``.edf`` containers are accepted from
untrusted callers. Legacy ``.pt`` bundles require an explicit ``trusted=True``
because they are Python pickles; the HTTP layer grants that only to an internal
service token when the trusted-mode flags are enabled.
"""

from __future__ import annotations

import hashlib
import io
from dataclasses import dataclass
from pathlib import Path

import numpy as np

from .config import PreprocessConfig
from .edf import EdfLimits, read_edf, read_edf_bytes
from .labels import EPOCH_SECONDS, NUM_CLASSES, RECORDING_RATE_HZ
from .limits import LimitError, LoadLimits, load_limits
from .preprocessing import as_epoch_matrix, resample
from .safe_format import SafeFormatError, read_sseeg

PUBLIC_EXTENSIONS = (".sseeg", ".npy", ".edf")
TRUSTED_EXTENSIONS = PUBLIC_EXTENSIONS + (".pt",)
SUPPORTED_EXTENSIONS = TRUSTED_EXTENSIONS
MAX_AMPLITUDE = 1_000_000.0


class UnsupportedRecordingError(ValueError):
    """The recording format is not accepted for this trust level."""


@dataclass
class Recording:
    name: str
    samples: np.ndarray  # (epochs, 3000) float32
    labels: np.ndarray | None  # (epochs,) int64 or None
    digest: str | None = None
    source: str = "unknown"

    def __len__(self) -> int:
        return int(self.samples.shape[0])


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _to_epochs(samples: object, labels: object | None, name: str) -> Recording:
    try:
        array = as_epoch_matrix(np.asarray(samples))
    except ValueError as error:
        raise ValueError(f"{name}: {error}") from error
    if array.shape[1] != 3000:
        raise ValueError(f"{name}: expected 3000 samples per 30-second epoch")
    if not np.isfinite(array).all():
        raise ValueError(f"{name}: samples contain NaN or infinity")
    if float(np.max(np.abs(array))) > MAX_AMPLITUDE:
        raise ValueError(f"{name}: samples exceed the supported amplitude range")
    if labels is None:
        return Recording(name=name, samples=array, labels=None)
    label_array = np.asarray(labels).reshape(-1).astype(np.int64)
    if label_array.size != array.shape[0]:
        raise ValueError(
            f"{name}: {array.shape[0]} epochs but {label_array.size} labels"
        )
    if label_array.min() < 0 or label_array.max() >= NUM_CLASSES:
        raise ValueError(f"{name}: labels outside 0-{NUM_CLASSES - 1}")
    return Recording(name=name, samples=array, labels=label_array)


def _check_limits(recording: Recording, limits: LoadLimits, name: str) -> None:
    if len(recording) > limits.max_epochs:
        raise LimitError(
            f"{name}: {len(recording)} epochs exceeds ML_MAX_EPOCHS ({limits.max_epochs})"
        )
    if len(recording) * EPOCH_SECONDS > limits.max_seconds:
        raise LimitError(f"{name}: recording exceeds ML_MAX_RECORDING_HOURS")


def _load_pt(path: Path) -> Recording:
    import torch  # lazy: only needed for trusted .pt inputs

    bundle = torch.load(path, map_location="cpu", weights_only=False)
    return _recording_from_pt_bundle(bundle, path.name)


def _recording_from_pt_bundle(bundle: object, name: str) -> Recording:
    if isinstance(bundle, dict):
        samples = bundle.get("samples")
        labels = bundle.get("labels")
        if samples is None:
            raise ValueError(f"{name}: missing 'samples'")
        if hasattr(samples, "detach"):
            samples = samples.detach().cpu().numpy()
        if labels is not None and hasattr(labels, "detach"):
            labels = labels.detach().cpu().numpy()
        return _to_epochs(samples, labels, name)
    samples = bundle.detach().cpu().numpy() if hasattr(bundle, "detach") else bundle
    return _to_epochs(samples, None, name)


def _npy_header(data: bytes, name: str) -> tuple[tuple[int, ...], np.dtype, int]:
    """Inspect a ``.npy`` header before NumPy allocates the array."""

    from numpy.lib import format as npformat

    handle = io.BytesIO(data)
    try:
        version = npformat.read_magic(handle)
        if version == (1, 0):
            shape, _fortran, dtype = npformat.read_array_header_1_0(handle)
        elif version == (2, 0):
            shape, _fortran, dtype = npformat.read_array_header_2_0(handle)
        else:
            shape, _fortran, dtype = npformat._read_array_header(handle, version)  # type: ignore[attr-defined]
    except (ValueError, OSError) as error:
        raise ValueError(f"{name}: invalid .npy header") from error
    if dtype.hasobject or dtype.kind not in "fiu":
        raise ValueError(f"{name}: unsupported .npy dtype {dtype}")
    if len(shape) not in (1, 2, 3):
        raise ValueError(f"{name}: unsupported .npy shape {shape}")
    if len(shape) == 3 and shape[-1] != 1:
        raise ValueError(f"{name}: only single-channel .npy arrays are supported")
    return tuple(int(value) for value in shape), dtype, handle.tell()


def _load_npy(path: Path, limits: LoadLimits) -> Recording:
    data = path.read_bytes()
    shape, dtype, header_end = _npy_header(data, path.name)
    expected = int(np.prod(shape, dtype=np.int64)) * dtype.itemsize
    if expected > limits.max_bytes:
        raise LimitError(f"{path.name}: payload exceeds ML_MAX_UPLOAD_MB")
    if len(data) - header_end != expected:
        raise ValueError(f"{path.name}: .npy payload length does not match its header")
    array = np.load(io.BytesIO(data), allow_pickle=False)
    if array.ndim == 1:
        return _to_epochs(segment_signal(array), None, path.name)
    return _to_epochs(array, None, path.name)


def _load_npy_bytes(data: bytes, name: str, limits: LoadLimits) -> Recording:
    shape, dtype, header_end = _npy_header(data, name)
    expected = int(np.prod(shape, dtype=np.int64)) * dtype.itemsize
    if expected > limits.max_bytes:
        raise LimitError(f"{name}: payload exceeds ML_MAX_UPLOAD_MB")
    if len(data) - header_end != expected:
        raise ValueError(f"{name}: .npy payload length does not match its header")
    array = np.load(io.BytesIO(data), allow_pickle=False)
    if array.ndim == 1:
        return _to_epochs(segment_signal(array), None, name)
    return _to_epochs(array, None, name)


def _edf_limits(limits: LoadLimits) -> EdfLimits:
    return EdfLimits(max_bytes=limits.max_bytes, max_seconds=limits.max_seconds)


def _load_edf(path: Path, config: PreprocessConfig, limits: LoadLimits) -> Recording:
    signal = read_edf(path, limits=_edf_limits(limits))
    resampled = resample(signal.signal, int(round(signal.sample_rate)), RECORDING_RATE_HZ)
    return _to_epochs(segment_signal(resampled, config.epoch_samples), None, path.name)


def _load_edf_bytes(
    data: bytes, name: str, config: PreprocessConfig, limits: LoadLimits
) -> Recording:
    signal = read_edf_bytes(data, limits=_edf_limits(limits))
    resampled = resample(signal.signal, int(round(signal.sample_rate)), RECORDING_RATE_HZ)
    return _to_epochs(segment_signal(resampled, config.epoch_samples), None, name)


def segment_signal(signal_1d: np.ndarray, epoch_samples: int = 3000) -> np.ndarray:
    """Split a continuous signal into fixed-size epochs.

    A trailing fragment longer than half an epoch is zero-padded into a full
    epoch; shorter fragments are dropped.
    """

    values = np.asarray(signal_1d, dtype=np.float32).reshape(-1)
    full = values.shape[0] // epoch_samples
    remainder = values.shape[0] - full * epoch_samples
    if remainder * 2 >= epoch_samples:
        values = np.concatenate([values, np.zeros(epoch_samples - remainder, dtype=np.float32)])
    else:
        values = values[: full * epoch_samples]
    if values.size == 0:
        raise ValueError("signal is shorter than one 30-second epoch")
    return values.reshape(-1, epoch_samples)


def load_recording(
    path: str | Path,
    config: PreprocessConfig,
    *,
    trusted: bool = False,
    limits: LoadLimits | None = None,
) -> Recording:
    """Load any supported recording into 30-second epochs.

    ``trusted=True`` is required for ``.pt`` pickle bundles and must never be
    derived from a public HTTP request without the internal-token checks.
    """

    active = limits or load_limits()
    recording_path = Path(path)
    try:
        size = recording_path.stat().st_size
    except OSError as error:
        raise FileNotFoundError(f"EEG file not found: {recording_path.name}") from error
    if size > active.max_bytes:
        raise LimitError(
            f"EEG file exceeds ML_MAX_UPLOAD_MB ({active.max_megabytes} MB)"
        )

    suffix = recording_path.suffix.lower()
    if suffix == ".sseeg":
        safe = read_sseeg(recording_path, active)
        recording = _to_epochs(safe.samples, None, recording_path.name)
    elif suffix == ".npy":
        recording = _load_npy(recording_path, active)
    elif suffix == ".edf":
        recording = _load_edf(recording_path, config, active)
    elif suffix == ".pt":
        if not trusted:
            raise UnsupportedRecordingError(
                "Legacy .pt uploads are disabled. Use .sseeg, .npy, or .edf."
            )
        recording = _load_pt(recording_path)
    else:
        raise UnsupportedRecordingError(
            f"Unsupported recording type: {recording_path.suffix or '(none)'}"
        )
    _check_limits(recording, active, recording_path.name)
    recording.digest = sha256_file(recording_path)
    recording.source = suffix.lstrip(".")
    return recording


def load_recording_bytes(
    data: bytes,
    filename: str,
    config: PreprocessConfig,
    *,
    trusted: bool = False,
    limits: LoadLimits | None = None,
) -> Recording:
    """Load an uploaded recording from memory without writing a temporary file."""

    active = limits or load_limits()
    if len(data) > active.max_bytes:
        raise LimitError(
            f"EEG file exceeds ML_MAX_UPLOAD_MB ({active.max_megabytes} MB)"
        )
    suffix = Path(filename or "").suffix.lower()
    if suffix == ".sseeg":
        from .safe_format import decode_sseeg

        safe = decode_sseeg(data, active)
        recording = _to_epochs(safe.samples, None, filename)
    elif suffix == ".npy":
        recording = _load_npy_bytes(data, filename, active)
    elif suffix == ".edf":
        recording = _load_edf_bytes(data, filename, config, active)
    elif suffix == ".pt":
        if not trusted:
            raise UnsupportedRecordingError(
                "Legacy .pt uploads are disabled. Use .sseeg, .npy, or .edf."
            )
        import torch

        bundle = torch.load(io.BytesIO(data), map_location="cpu", weights_only=False)
        recording = _recording_from_pt_bundle(bundle, filename)
    else:
        raise UnsupportedRecordingError(
            f"Unsupported recording type: {suffix or '(none)'}"
        )
    _check_limits(recording, active, filename)
    recording.digest = sha256_bytes(data)
    recording.source = suffix.lstrip(".")
    return recording


def discover_recordings(
    directory: str | Path,
    config: PreprocessConfig,
    require_labels: bool = False,
    extensions: tuple[str, ...] = SUPPORTED_EXTENSIONS,
    *,
    trusted: bool = True,
    limits: LoadLimits | None = None,
) -> list[Recording]:
    """Load recordings from a directory, dropping exact duplicates.

    Local training data is trusted by default (``.pt`` bundles are accepted);
    HTTP callers must use the public loaders instead.
    """

    active = limits or load_limits()
    root = Path(directory)
    recordings: list[Recording] = []
    seen: set[str] = set()
    for path in sorted(root.iterdir()):
        if not path.is_file() or path.suffix.lower() not in extensions:
            continue
        digest = sha256_file(path)
        if digest in seen:
            continue
        seen.add(digest)
        recording = load_recording(path, config, trusted=trusted, limits=active)
        if require_labels and recording.labels is None:
            continue
        recordings.append(recording)
    return recordings


def window_matrix(
    epochs: np.ndarray,
    centers: np.ndarray,
    context_epochs: int,
) -> np.ndarray:
    """Gather one context window per center epoch using edge padding.

    Returns ``(len(centers), context_epochs, epoch_samples)`` float32. Windows
    never cross a recording boundary because callers pass one recording at a
    time.
    """

    if context_epochs % 2 != 1:
        raise ValueError("context_epochs must be odd")
    half = context_epochs // 2
    matrix = np.asarray(epochs, dtype=np.float32)
    padded = np.pad(matrix, ((half, half), (0, 0)), mode="edge")
    offsets = np.arange(context_epochs)
    indices = np.asarray(centers, dtype=np.int64)[:, None] + offsets[None, :]
    return np.ascontiguousarray(padded[indices])
