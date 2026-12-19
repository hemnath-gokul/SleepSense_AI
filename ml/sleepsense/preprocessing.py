"""Deterministic EEG preprocessing.

Every step is per-epoch and independent of the page being requested, which
fixes the original serving path's page-dependent StandardScaler leakage: the
same epoch now produces the same features regardless of its
neighbours or the requested page.
"""

from __future__ import annotations

from functools import lru_cache

import numpy as np
from scipy import signal

from .config import PreprocessConfig


def as_epoch_matrix(samples: np.ndarray) -> np.ndarray:
    """Normalise supported shapes to ``(epochs, samples)`` float32.

    Accepted: ``(n, samples)``, ``(n, samples, 1)``. A single 1-D signal is
    segmented elsewhere; this helper is intentionally strict.
    """

    array = np.asarray(samples)
    if array.ndim == 3 and array.shape[-1] == 1:
        array = array[..., 0]
    if array.ndim != 2:
        raise ValueError(f"expected (epochs, samples), got {array.shape}")
    return np.ascontiguousarray(array, dtype=np.float32)


@lru_cache(maxsize=8)
def _bandpass_sos(sample_rate: int, low: float, high: float, order: int) -> np.ndarray:
    nyquist = 0.5 * sample_rate
    if not 0 < low < high < nyquist:
        raise ValueError(f"invalid band {low}-{high} Hz for {sample_rate} Hz")
    return signal.butter(order, [low / nyquist, high / nyquist], btype="band", output="sos")


def bandpass(epochs: np.ndarray, config: PreprocessConfig) -> np.ndarray:
    """Zero-phase band-pass filtering along the sample axis."""

    if epochs.size == 0:
        return epochs.astype(np.float32, copy=False)
    sos = _bandpass_sos(config.sample_rate, config.bandpass_low, config.bandpass_high, config.filter_order)
    filtered = signal.sosfiltfilt(sos, epochs, axis=-1)
    return filtered.astype(np.float32, copy=False)


def normalize(epochs: np.ndarray) -> np.ndarray:
    """Per-epoch z-score with a bounded range for numerical stability."""

    if epochs.size == 0:
        return epochs.astype(np.float32, copy=False)
    mean = epochs.mean(axis=-1, keepdims=True)
    std = epochs.std(axis=-1, keepdims=True)
    normalized = (epochs - mean) / (std + 1e-6)
    return np.clip(normalized, -8.0, 8.0).astype(np.float32, copy=False)


def resample(signal_1d: np.ndarray, source_rate: int, target_rate: int) -> np.ndarray:
    """Polyphase resampling to the model sample rate."""

    if source_rate == target_rate:
        return np.asarray(signal_1d, dtype=np.float32)
    if source_rate <= 0:
        raise ValueError("source_rate must be positive")
    from math import gcd

    divisor = gcd(int(source_rate), int(target_rate))
    up = int(target_rate) // divisor
    down = int(source_rate) // divisor
    resampled = signal.resample_poly(
        np.asarray(signal_1d, dtype=np.float64), up, down, axis=-1
    )
    return resampled.astype(np.float32)


def model_epoch_samples(config: PreprocessConfig) -> int:
    """Number of samples per epoch as seen by the model."""

    return int(round(config.epoch_samples * config.model_rate / config.sample_rate))


def prepare_epochs(samples: np.ndarray, config: PreprocessConfig) -> np.ndarray:
    """Band-pass, normalise, and decimate raw epochs.

    All steps are per-epoch: the features for one epoch never depend on the
    page or recording neighbours it was requested with.
    """

    matrix = as_epoch_matrix(samples)
    filtered = bandpass(matrix, config)
    if config.model_rate != config.sample_rate:
        filtered = resample(filtered, config.sample_rate, config.model_rate)
    return normalize(filtered)


def band_powers(epochs: np.ndarray, sample_rate: int) -> np.ndarray:
    """Log spectral power in the five standard sleep bands.

    Used by the deterministic fallback predictor and by reports. Returns an
    ``(epochs, 5)`` float32 matrix ordered delta, theta, alpha, sigma, beta.
    """

    matrix = as_epoch_matrix(epochs)
    freqs = np.fft.rfftfreq(matrix.shape[-1], d=1.0 / sample_rate)
    spectrum = np.abs(np.fft.rfft(matrix, axis=-1)) ** 2
    bands = ((0.5, 4.0), (4.0, 8.0), (8.0, 12.0), (12.0, 16.0), (16.0, 30.0))
    powers = np.zeros((matrix.shape[0], len(bands)), dtype=np.float32)
    for index, (low, high) in enumerate(bands):
        mask = (freqs >= low) & (freqs < high)
        powers[:, index] = spectrum[:, mask].mean(axis=-1) if mask.any() else 0.0
    return np.log1p(powers).astype(np.float32)
