"""Convert a trusted recording into the safe ``.sseeg`` v1 container.

This is an offline/local tool. It is the only supported place where a legacy
``.pt`` pickle is read, and it never accepts input from an HTTP request.

Examples::

    python -m tools.convert_recording \
        --input ../backend/uploads/night.pt \
        --output recordings/night.sseeg

    python -m tools.convert_recording --input night.edf --output night.sseeg
"""

from __future__ import annotations

import argparse
from pathlib import Path

from sleepsense.config import load_config
from sleepsense.data import load_recording
from sleepsense.safe_format import read_sseeg, write_sseeg


def convert(input_path: Path, output_path: Path) -> None:
    config = load_config()
    recording = load_recording(input_path, config.preprocess, trusted=True)
    output_path.parent.mkdir(parents=True, exist_ok=True)
    write_sseeg(output_path, recording.samples)
    verified = read_sseeg(output_path)
    if verified.samples.shape != recording.samples.shape:
        raise RuntimeError("converted .sseeg failed its shape check")
    print(
        f"wrote {output_path} ({recording.samples.shape[0]} epochs, "
        f"{recording.samples.shape[1]} samples/epoch, "
        f"{output_path.stat().st_size} bytes)"
    )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True, help=".pt/.npy/.edf input")
    parser.add_argument("--output", type=Path, required=True, help="destination .sseeg")
    args = parser.parse_args()
    if args.output.suffix.lower() != ".sseeg":
        raise SystemExit("--output must end with .sseeg")
    convert(args.input, args.output)


if __name__ == "__main__":
    main()
