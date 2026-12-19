"""Verify every artifact listed in ``artifacts/manifest.json``.

Usage (from the repository root)::

    PYTHONPATH=ml python ml/tools/verify_artifacts.py --dir ml/artifacts

Exits non-zero on a missing file, size mismatch, or SHA-256 mismatch. Suitable
for CI and for a deployment pre-flight check.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from sleepsense.artifacts import ArtifactError, verify_directory


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dir", type=Path, default=Path("ml/artifacts"))
    args = parser.parse_args(argv)

    try:
        report = verify_directory(args.dir)
    except (ArtifactError, OSError) as error:
        print(f"artifact verification failed: {error}", file=sys.stderr)
        return 2

    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
