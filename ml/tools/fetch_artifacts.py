"""Install the pinned model artifacts from a release URL or a local bundle.

Examples (from the repository root)::

    # Download + verify a published release bundle
    PYTHONPATH=ml python ml/tools/fetch_artifacts.py \
        --dir ml/artifacts --base-url https://github.com/OWNER/REPO/releases/download/temporal-v1

    # Copy + verify an artifact bundle produced by another machine
    PYTHONPATH=ml python ml/tools/fetch_artifacts.py \
        --dir ml/artifacts --source-dir /media/usb/sleepsense-temporal-v1

    # Check what is already installed (no writes)
    PYTHONPATH=ml python ml/tools/fetch_artifacts.py --dir ml/artifacts --check

The manifest is the source of truth. Files are written to a temporary name and
atomically replaced only after the size and SHA-256 match.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path

from sleepsense.artifacts import (
    ArtifactError,
    download_artifact,
    install_artifact,
    manifest_artifacts,
    read_manifest,
    verify_directory,
)


def _entry_url(entry: dict[str, object], base_url: str, name: str) -> str:
    explicit = entry.get("url")
    if isinstance(explicit, str) and explicit.strip():
        return explicit.strip()
    if not base_url:
        raise ArtifactError(
            f"{name} has no url and no --base-url was provided"
        )
    return f"{base_url.rstrip('/')}/{name}"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dir", type=Path, default=Path("ml/artifacts"))
    parser.add_argument(
        "--base-url",
        default=os.getenv("ML_ARTIFACT_BASE_URL", ""),
        help="release directory URL containing the artifact filenames",
    )
    parser.add_argument(
        "--source-dir",
        type=Path,
        default=None,
        help="local directory containing the artifact filenames",
    )
    parser.add_argument("--check", action="store_true", help="verify existing files only")
    parser.add_argument("--timeout", type=float, default=60.0)
    args = parser.parse_args(argv)

    if args.check:
        try:
            print(json.dumps(verify_directory(args.dir), indent=2))
        except (ArtifactError, OSError) as error:
            print(f"artifact verification failed: {error}", file=sys.stderr)
            return 2
        return 0

    manifest = read_manifest(args.dir)
    if manifest is None:
        print(f"missing {args.dir / 'manifest.json'}", file=sys.stderr)
        return 2
    entries = manifest_artifacts(manifest)
    if not entries:
        print("manifest does not list any artifacts", file=sys.stderr)
        return 2
    if not args.source_dir and not args.base_url:
        print("provide --base-url or --source-dir (or use --check)", file=sys.stderr)
        return 2

    installed: list[str] = []
    for name in sorted(entries):
        destination = args.dir / name
        try:
            if args.source_dir:
                install_artifact(args.source_dir / name, destination)
            else:
                download_artifact(
                    name,
                    _entry_url(entries[name], args.base_url, name),
                    destination,
                    timeout=args.timeout,
                )
        except (ArtifactError, OSError) as error:
            print(f"failed to install {name}: {error}", file=sys.stderr)
            return 2
        installed.append(name)

    print(
        json.dumps(
            {
                "active_version": manifest.get("active_version"),
                "installed": installed,
                "directory": str(args.dir),
            },
            indent=2,
        )
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
