"""SleepSense ML package.

The serving entry point is ``api.py``; everything model-related lives here so
the API layer stays thin and testable. Heavy dependencies (torch, onnxruntime,
Gemini) are imported lazily by :mod:`sleepsense.runtime` and
:mod:`sleepsense.report`.
"""

from .config import AppConfig, load_config
from .labels import NUM_CLASSES, STAGE_NAMES, stage_name

__all__ = ["AppConfig", "load_config", "NUM_CLASSES", "STAGE_NAMES", "stage_name"]
