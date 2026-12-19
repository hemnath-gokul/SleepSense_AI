"""Preprocessing must be deterministic, per-epoch, and free of page leakage."""

from __future__ import annotations

import numpy as np
import pytest

from sleepsense.config import PreprocessConfig
from sleepsense.preprocessing import (
    as_epoch_matrix,
    band_powers,
    model_epoch_samples,
    normalize,
    prepare_epochs,
    resample,
)

from tests.helpers import make_epochs


def test_as_epoch_matrix_accepts_squeezed_channel_axis(rng):
    epochs = make_epochs(rng, count=4)
    squeezed = as_epoch_matrix(epochs[..., None])
    assert squeezed.shape == (4, 3000)
    assert squeezed.dtype == np.float32
    assert np.array_equal(squeezed, epochs)


def test_as_epoch_matrix_rejects_wrong_rank():
    with pytest.raises(ValueError):
        as_epoch_matrix(np.zeros((4, 3000, 2), dtype=np.float32))


def test_prepare_epochs_matches_configured_model_rate(config):
    epochs = make_epochs(np.random.default_rng(7), count=6)
    prepared = prepare_epochs(epochs, config.preprocess)
    assert prepared.shape == (6, model_epoch_samples(config.preprocess))
    assert prepared.shape == (6, 750)
    assert np.isfinite(prepared).all()
    assert np.abs(prepared).max() <= 8.0


def test_prepare_epochs_is_page_independent(config):
    epochs = make_epochs(np.random.default_rng(11), count=64)
    page = prepare_epochs(epochs, config.preprocess)
    alone = prepare_epochs(epochs[17:18], config.preprocess)
    assert np.array_equal(alone[0], page[17])
    subset = prepare_epochs(epochs[[3, 17, 50]], config.preprocess)
    assert np.array_equal(subset[1], page[17])


def test_prepare_epochs_does_not_mutate_input(config):
    epochs = make_epochs(np.random.default_rng(3), count=3)
    original = epochs.copy()
    prepare_epochs(epochs, config.preprocess)
    assert np.array_equal(epochs, original)


def test_normalize_is_bounded_and_zero_mean():
    values = np.asarray([[0.0, 1.0, -1.0, 3.0]], dtype=np.float32)
    normalized = normalize(values)
    assert abs(float(normalized.mean())) < 1e-6
    assert np.abs(normalized).max() <= 8.0
    assert np.array_equal(normalize(values), normalized)


def test_normalize_handles_constant_epochs():
    constant = np.ones((2, 32), dtype=np.float32)
    assert np.array_equal(normalize(constant), np.zeros((2, 32), dtype=np.float32))


def test_resample_changes_length_and_preserves_band():
    t = np.arange(3000) / 1000.0
    signal = np.sin(2 * np.pi * 10.0 * t)
    downsampled = resample(signal, 1000, 250)
    assert downsampled.shape == (750,)
    spectrum = np.abs(np.fft.rfft(downsampled))
    peak = np.fft.rfftfreq(750, d=1 / 250)[int(np.argmax(spectrum))]
    assert peak == pytest.approx(10.0, abs=0.5)
    assert np.array_equal(resample(signal, 1000, 1000), signal.astype(np.float32))


def test_band_powers_shape_and_finiteness(config):
    epochs = prepare_epochs(make_epochs(np.random.default_rng(5), count=5), config.preprocess)
    powers = band_powers(epochs, config.preprocess.model_rate)
    assert powers.shape == (5, 5)
    assert np.isfinite(powers).all()
    assert (powers >= 0).all()


def test_invalid_model_rate_is_rejected():
    with pytest.raises(ValueError):
        PreprocessConfig(model_rate=4000)
    with pytest.raises(ValueError):
        PreprocessConfig(model_rate=0)


def test_high_frequency_content_is_not_aliased_into_the_model_bands(config):
    """A 300 Hz tone must be filtered out, not folded onto 50 Hz by decimation."""

    t = np.arange(3000) / 1000.0
    mixed = (0.3 * np.sin(2 * np.pi * 10.0 * t) + np.sin(2 * np.pi * 300.0 * t))[None, :]
    prepared = prepare_epochs(mixed.astype(np.float32), config.preprocess)[0]
    spectrum = np.abs(np.fft.rfft(prepared)) ** 2
    freqs = np.fft.rfftfreq(len(prepared), d=1 / config.preprocess.model_rate)

    def power(low: float, high: float) -> float:
        return float(spectrum[(freqs >= low) & (freqs < high)].sum())

    alias = power(48.0, 52.0)
    alpha = power(8.0, 12.0)
    assert alpha > 0
    assert alias < 0.2 * alpha
