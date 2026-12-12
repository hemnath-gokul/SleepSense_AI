"""Write ``artifacts/manifest.json`` with sizes and SHA-256 hashes.

Usage (from the repository root)::

    PYTHONPATH=ml python ml/tools/build_manifest.py --dir ml/artifacts --version temporal-v1

Run this after training/exporting a new version. Only the manifest and small
metadata JSON files are committed; the ``.pt``/``.onnx`` binaries stay ignored.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

from sleepsense.artifacts import MANIFEST_NAME, read_manifest, write_manifest

VERSIONED_SUFFIXES = {".onnx", ".pt", ".json"}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dir", type=Path, default=Path("ml/artifacts"))
    parser.add_argument("--version", required=True, help="active model version, e.g. temporal-v1")
    parser.add_argument("--updated-at", default=None, help="stable ISO-8601 timestamp")
    parser.add_argument(
        "--file",
        dest="files",
        type=Path,
        action="append",
        default=None,
        help="artifact to include (repeatable); defaults to *.onnx, *.pt, *.json",
    )
    args = parser.parse_args(argv)

    directory = args.dir
    if not directory.is_dir():
        raise SystemExit(f"artifact directory not found: {directory}")

    existing = read_manifest(directory) or {}
    updated_at = args.updated_at or existing.get("updated_at")
    if not updated_at:
        metadata = directory / f"{args.version}.json"
        try:
            updated_at = json.loads(metadata.read_text(encoding="utf-8")).get("created_at")
        except (OSError, ValueError):
            updated_at = None

    if args.files:
        files = list(args.files)
    else:
        files = [
            path
            for path in directory.iterdir()
            if path.is_file()
            and path.name != MANIFEST_NAME
            and path.suffix.lower() in VERSIONED_SUFFIXES
        ]
    if not files:
        raise SystemExit("no artifacts to pin; expected a .onnx, .pt, or metadata .json")

    manifest = write_manifest(
        directory, files, active_version=args.version, updated_at=updated_at
    )
    print(
        json.dumps(
            {
                "manifest": str(directory / MANIFEST_NAME),
                "active_version": manifest["active_version"],
                "artifacts": sorted(manifest["artifacts"]),
            },
            indent=2,
        )
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
