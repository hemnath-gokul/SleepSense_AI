"""Canonical sleep-stage labels shared by training, inference, and reports."""

from __future__ import annotations

STAGE_NAMES: dict[int, str] = {
    0: "Wake",
    1: "N1",
    2: "N2",
    3: "N3",
    4: "REM",
}
NUM_CLASSES = len(STAGE_NAMES)

# Legacy display strings returned by ``labeled_preds``. Kept byte-for-byte
# compatible with the original API.
STAGE_CURRENT_VALUES: dict[str, str] = {
    "Wake": "1-2",
    "N1": "1-1.5",
    "N2": "1-1.5",
    "N3": "0.75-1.5",
    "REM": "1-2",
}

# Short codes used in compact AASM summaries and prompts.
STAGE_CODES: dict[int, str] = {0: "W", 1: "N1", 2: "N2", 3: "N3", 4: "R"}


def stage_name(stage: int) -> str:
    """Return the display name for a numeric stage, or ``Unknown (n)``."""

    return STAGE_NAMES.get(int(stage), f"Unknown ({stage})")


def current_value(stage: int) -> str:
    """Return the legacy ``currentValue`` string for a stage."""

    return STAGE_CURRENT_VALUES.get(stage_name(stage), "")

# Every 3000-sample epoch covers 30 seconds at 100 Hz. ``PreprocessConfig`` still
# calls the rate 1000 Hz: the shipped model was trained through filters designed
# for that nominal rate, so the value must not change without retraining.
EPOCH_SECONDS = 30
RECORDING_RATE_HZ = 100
