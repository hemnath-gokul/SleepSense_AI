"""Recording loading, deduplication, segmentation, and temporal windowing."""

from __future__ import annotations

from pathlib import Path

import numpy as np
import pytest

from sleepsense.data import (
    Recording,
    discover_recordings,
    load_recording,
    load_recording_bytes,
    segment_signal,
    sha256_file,
    window_matrix,
)

from tests.helpers import make_bundle, make_epochs


def test_window_matrix_pads_edges_and_preserves_centres(rng):
    epochs = rng.normal(size=(10, 32)).astype(np.float32)
    windows = window_matrix(epochs, np.arange(10), context_epochs=5)
    assert windows.shape == (10, 5, 32)
    # First window is edge-padded with epoch 0 on the left.
    assert np.array_equal(windows[0, 0], epochs[0])
    assert np.array_equal(windows[0, 2], epochs[0])
    assert np.array_equal(windows[0, 3], epochs[1])
    # The centre of every window is the requested epoch.
    for index in range(10):
        assert np.array_equal(windows[index, 2], epochs[index])
    # Last window is edge-padded on the right.
    assert np.array_equal(windows[-1, -1], epochs[-1])


def test_window_matrix_requires_odd_context(rng):
    with pytest.raises(ValueError):
        window_matrix(rng.normal(size=(4, 32)).astype(np.float32), np.arange(4), 4)


def test_segment_signal_drops_short_tail_and_pads_long_tail():
    full = (np.arange(3000 * 3 + 100) % 17).astype(np.float32)
    epochs = segment_signal(full, 3000)
    assert epochs.shape == (3, 3000)
    padded = segment_signal(np.ones(3000 + 1600, dtype=np.float32), 3000)
    assert padded.shape == (2, 3000)
    assert np.all(padded[1, 1600:] == 0.0)


def test_segment_signal_rejects_tiny_signal():
    with pytest.raises(ValueError):
        segment_signal(np.zeros(1200, dtype=np.float32), 3000)


def test_load_npy_1d_and_2d(tmp_path, config):
    rng = np.random.default_rng(2)
    one_dimensional = tmp_path / "signal.npy"
    np.save(one_dimensional, make_epochs(rng, count=3).reshape(-1))
    recording = load_recording(one_dimensional, config.preprocess)
    assert recording.samples.shape == (3, 3000)
    assert recording.labels is None
    assert recording.source == "npy"

    two_dimensional = tmp_path / "epochs.npy"
    np.save(two_dimensional, make_epochs(rng, count=4))
    recording = load_recording(two_dimensional, config.preprocess)
    assert recording.samples.shape == (4, 3000)


def test_load_pt_numpy_bundle_and_labels(tmp_path, config):
    rng = np.random.default_rng(3)
    epochs = make_epochs(rng, count=6)
    labels = np.array([0, 1, 2, 3, 4, 2], dtype=np.int32)
    path = make_bundle(tmp_path / "bundle.pt", epochs, labels)
    recording = load_recording(path, config.preprocess, trusted=True)
    assert recording.samples.shape == (6, 3000)
    assert np.array_equal(recording.labels, labels.astype(np.int64))


def test_load_pt_torch_tensor_bundle_roundtrip(tmp_path, config):
    import torch

    epochs = make_epochs(np.random.default_rng(4), count=5)
    path = make_bundle(tmp_path / "tensors.pt", epochs, np.arange(5), torch_tensors=True)
    recording = load_recording(path, config.preprocess, trusted=True)
    assert isinstance(recording.samples, np.ndarray)
    assert recording.samples.dtype == np.float32
    assert np.array_equal(recording.labels, np.arange(5))
    assert torch.is_tensor(torch.load(path, weights_only=False)["samples"])


def test_bundle_label_count_mismatch_is_rejected(tmp_path, config):
    path = make_bundle(
        tmp_path / "bad.pt", make_epochs(np.random.default_rng(5), count=4), np.zeros(3)
    )
    with pytest.raises(ValueError, match="labels"):
        load_recording(path, config.preprocess, trusted=True)


def test_bundle_out_of_range_labels_are_rejected(tmp_path, config):
    path = make_bundle(
        tmp_path / "bad-range.pt",
        make_epochs(np.random.default_rng(6), count=4),
        np.array([0, 1, 2, 9]),
    )
    with pytest.raises(ValueError, match="outside"):
        load_recording(path, config.preprocess, trusted=True)


def test_missing_recording_error_hides_the_server_path(tmp_path, config):
    with pytest.raises(FileNotFoundError) as error:
        load_recording(tmp_path / "gone.npy", config.preprocess)
    assert str(error.value) == "EEG file not found: gone.npy"


def test_unsupported_extension_is_rejected(tmp_path, config):
    path = tmp_path / "notes.txt"
    path.write_text("hello", encoding="utf-8")
    with pytest.raises(ValueError, match="Unsupported"):
        load_recording(path, config.preprocess)


def test_discover_recordings_deduplicates_exact_copies(tmp_path, config):
    rng = np.random.default_rng(7)
    make_bundle(tmp_path / "a.pt", make_epochs(rng, count=5), np.zeros(5, dtype=np.int64))
    make_bundle(tmp_path / "b.pt", make_epochs(rng, count=5), np.zeros(5, dtype=np.int64))
    # Same bytes as b.pt (copied) must be dropped.
    (tmp_path / "copy.pt").write_bytes((tmp_path / "b.pt").read_bytes())
    recordings = discover_recordings(tmp_path, config.preprocess, require_labels=True)
    assert [recording.name for recording in recordings] == ["a.pt", "b.pt"]
    digests = {recording.digest for recording in recordings}
    assert digests == {sha256_file(tmp_path / "a.pt"), sha256_file(tmp_path / "b.pt")}


def test_discover_recordings_can_skip_unlabelled(tmp_path, config):
    make_bundle(tmp_path / "labelled.pt", make_epochs(np.random.default_rng(8), count=4), np.zeros(4, dtype=np.int64))
    np.save(tmp_path / "unlabelled.npy", make_epochs(np.random.default_rng(9), count=4))
    all_recordings = discover_recordings(tmp_path, config.preprocess)
    labelled = discover_recordings(tmp_path, config.preprocess, require_labels=True)
    assert len(all_recordings) == 2
    assert [recording.name for recording in labelled] == ["labelled.pt"]


def test_load_recording_bytes_matches_file_loader(tmp_path, config):
    epochs = make_epochs(np.random.default_rng(10), count=5)
    labels = np.array([0, 1, 2, 3, 4], dtype=np.int64)
    path = make_bundle(tmp_path / "bytes.pt", epochs, labels)
    from_file = load_recording(path, config.preprocess, trusted=True)
    from_bytes = load_recording_bytes(
        path.read_bytes(), "bytes.pt", config.preprocess, trusted=True
    )
    assert np.array_equal(from_bytes.samples, from_file.samples)
    assert np.array_equal(from_bytes.labels, from_file.labels)
    assert from_bytes.digest == from_file.digest


def test_recording_len_counts_epochs(rng):
    recording = Recording(
        name="x", samples=make_epochs(rng, count=7), labels=None
    )
    assert len(recording) == 7
