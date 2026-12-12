"""EDF/EDF+ reader and writer tests."""

from __future__ import annotations

import numpy as np
import pytest

from sleepsense.edf import read_edf, read_edf_bytes, write_edf
from sleepsense.data import load_recording, segment_signal


def test_edf_roundtrip_preserves_signal(tmp_path):
    t = np.arange(4000) / 1000.0
    signal = (100.0 * np.sin(2 * np.pi * 3.0 * t)).astype(np.float64)
    path = tmp_path / "roundtrip.edf"
    write_edf(path, signal, sample_rate=1000, label="EEG Fpz-Cz")

    parsed = read_edf(path)
    assert parsed.sample_rate == pytest.approx(1000.0)
    assert parsed.label == "EEG Fpz-Cz"
    assert parsed.signal.shape == (4000,)
    # 16-bit quantisation, so allow a single ADC step.
    assert np.allclose(parsed.signal, signal, atol=1.0)


def test_edf_bytes_reader_matches_path_reader(tmp_path):
    signal = np.random.default_rng(0).normal(0, 25, 2500)
    path = tmp_path / "bytes.edf"
    write_edf(path, signal, sample_rate=500, label="EEG")
    from_path = read_edf(path)
    from_bytes = read_edf_bytes(path.read_bytes())
    assert np.array_equal(from_path.signal, from_bytes.signal)
    assert from_bytes.sample_rate == pytest.approx(500.0)


def test_edf_rejects_garbage():
    with pytest.raises(ValueError):
        read_edf_bytes(b"not an edf file at all")


def test_edf_loads_as_thirty_second_epochs(tmp_path, config):
    # 100 Hz is the rate the model was trained on, so samples pass through.
    signal = np.random.default_rng(3).normal(0, 40, 6000)
    write_edf(tmp_path / "native.edf", signal, sample_rate=100)
    native = load_recording(tmp_path / "native.edf", config.preprocess)
    assert native.samples.shape == (2, 3000)
    assert np.allclose(native.samples.reshape(-1), signal, atol=1.0)

    # One minute at any other rate is still two epochs.
    write_edf(tmp_path / "fast.edf", np.zeros(60 * 256), sample_rate=256)
    assert len(load_recording(tmp_path / "fast.edf", config.preprocess)) == 2


def test_edf_segments_into_fixed_size_epochs(tmp_path, config):
    signal = np.random.default_rng(1).normal(0, 40, 9000)
    path = tmp_path / "segments.edf"
    write_edf(path, signal, sample_rate=1000)
    parsed = read_edf(path)
    epochs = segment_signal(parsed.signal, config.preprocess.epoch_samples)
    assert epochs.shape == (3, 3000)

def _mixed_rate_edf(labels, rates, records=4):
    """Build a multi-channel EDF whose channels use different sampling rates."""

    count = len(labels)
    fields = [
        (labels, 16), ([""] * count, 80), (["uV"] * count, 8),
        (["-32768"] * count, 8), (["32767"] * count, 8),
        (["-32768"] * count, 8), (["32767"] * count, 8),
        ([""] * count, 80), ([str(rate) for rate in rates], 8), ([""] * count, 32),
    ]
    header = b"0".ljust(184) + str(256 * (count + 1)).encode().ljust(8) + b" " * 44
    header += str(records).encode().ljust(8) + b"1".ljust(8) + str(count).encode().ljust(4)
    for values, width in fields:
        header += b"".join(value.encode().ljust(width) for value in values)
    # Every sample holds (channel + 1) * 100 + record, so misreads are visible.
    body = b"".join(
        np.full(rate, (index + 1) * 100 + record, dtype="<i2").tobytes()
        for record in range(records)
        for index, rate in enumerate(rates)
    )
    return header + body


def test_edf_reads_the_eeg_channel_when_rates_differ():
    data = _mixed_rate_edf(["Resp", "EEG Fpz-Cz", "EMG"], [10, 100, 1])
    parsed = read_edf_bytes(data)
    assert parsed.label == "EEG Fpz-Cz"
    assert parsed.sample_rate == pytest.approx(100.0)
    assert parsed.signal.tolist() == np.repeat([200, 201, 202, 203], 100).tolist()


def test_edf_rejects_annotation_only_files():
    with pytest.raises(ValueError, match="only annotations"):
        read_edf_bytes(_mixed_rate_edf(["EDF Annotations"], [50]))
