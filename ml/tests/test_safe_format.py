"""Strict ``.sseeg`` v1 container tests."""

from __future__ import annotations

import json
import struct

import numpy as np
import pytest

from sleepsense.limits import LimitError, LoadLimits
from sleepsense.safe_format import (
    HEADER_LIMIT,
    MAGIC,
    SafeFormatError,
    decode_sseeg,
    encode_sseeg,
    read_sseeg,
    write_sseeg,
)

from tests.helpers import make_epochs


def _limits(**overrides) -> LoadLimits:
    values = dict(max_bytes=64 * 1024 * 1024, max_epochs=20_000, max_seconds=24 * 3600, allow_pickle=False)
    values.update(overrides)
    return LoadLimits(**values)


def _payload(header: dict[str, object], body: bytes = b"") -> bytes:
    encoded = json.dumps(header, separators=(",", ":")).encode("utf-8")
    return MAGIC + struct.pack("<I", len(encoded)) + encoded + body


def _header(**overrides: object) -> dict[str, object]:
    header: dict[str, object] = {
        "format": "sleepsense-eeg",
        "version": 1,
        "sample_rate_hz": 1000,
        "epoch_samples": 3000,
        "channels": 1,
        "dtype": "float32",
        "shape": [2, 3000],
    }
    header.update(overrides)
    return header


def test_roundtrip_preserves_samples_and_shape(tmp_path):
    epochs = make_epochs(np.random.default_rng(1), count=3)
    path = write_sseeg(tmp_path / "night.sseeg", epochs)
    decoded = read_sseeg(path)
    assert decoded.samples.shape == (3, 3000)
    assert decoded.sample_rate_hz == 1000
    assert decoded.epoch_samples == 3000
    assert decoded.channels == 1
    assert np.allclose(decoded.samples, epochs, atol=1e-6)


def test_encode_rejects_bad_shape():
    with pytest.raises(SafeFormatError):
        encode_sseeg(np.zeros((2, 2500), dtype=np.float32))


def test_encode_rejects_non_finite_samples():
    epochs = np.zeros((2, 3000), dtype=np.float32)
    epochs[0, 0] = np.nan
    with pytest.raises(SafeFormatError):
        encode_sseeg(epochs)


def test_decode_rejects_bad_magic():
    with pytest.raises(SafeFormatError):
        decode_sseeg(b"NOTSSEEG" + b"\x00" * 20, _limits())


def test_decode_rejects_unknown_header_key():
    with pytest.raises(SafeFormatError, match="header keys"):
        decode_sseeg(_payload(_header(extra=True)), _limits())


def test_decode_rejects_missing_header_key():
    header = _header()
    del header["channels"]
    with pytest.raises(SafeFormatError, match="header keys"):
        decode_sseeg(_payload(header), _limits())


@pytest.mark.parametrize(
    "field,value",
    [
        ("format", "something-else"),
        ("version", 2),
        ("sample_rate_hz", 500),
        ("epoch_samples", 1500),
        ("channels", 2),
        ("dtype", "float64"),
    ],
)
def test_decode_rejects_wrong_schema_values(field, value):
    with pytest.raises(SafeFormatError):
        decode_sseeg(_payload(_header(**{field: value})), _limits())


def test_decode_rejects_shape_mismatch():
    with pytest.raises(SafeFormatError, match="payload"):
        decode_sseeg(_payload(_header(shape=[2, 3000]), b"\x00" * 4), _limits())


def test_decode_rejects_trailing_bytes():
    body = np.zeros((2, 3000), dtype="<f4").tobytes() + b"\x00"
    with pytest.raises(SafeFormatError, match="payload"):
        decode_sseeg(_payload(_header(), body), _limits())


def test_decode_rejects_nan_payload():
    body = np.zeros((2, 3000), dtype="<f4")
    body[1, 5] = np.inf
    with pytest.raises(SafeFormatError, match="NaN"):
        decode_sseeg(_payload(_header(), body.tobytes()), _limits())


def test_decode_rejects_too_many_epochs():
    with pytest.raises(SafeFormatError, match="between 1 and"):
        decode_sseeg(
            _payload(_header(shape=[5, 3000]), np.zeros((5, 3000), dtype="<f4").tobytes()),
            _limits(max_epochs=4),
        )


def test_decode_rejects_oversized_payload():
    with pytest.raises(LimitError):
        decode_sseeg(
            _payload(_header(shape=[2, 3000]), np.zeros((2, 3000), dtype="<f4").tobytes()),
            _limits(max_bytes=1024),
        )


def test_decode_rejects_oversized_header():
    with pytest.raises(SafeFormatError, match="header"):
        decode_sseeg(MAGIC + struct.pack("<I", HEADER_LIMIT + 1) + b"{}", _limits())


def test_read_rejects_oversized_file(tmp_path):
    path = tmp_path / "big.sseeg"
    path.write_bytes(b"x" * 2048)
    with pytest.raises(LimitError):
        read_sseeg(path, _limits(max_bytes=1024))
