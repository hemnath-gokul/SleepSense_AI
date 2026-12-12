"""Typed configuration loaded from YAML with environment-variable overrides.

Only the standard library is required to read configuration so ``/health`` can
report the model version before torch is imported.
"""

from __future__ import annotations

import os
from dataclasses import asdict, dataclass, field, fields
from pathlib import Path
from typing import Any

ML_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_CONFIG_PATH = ML_ROOT / "configs" / "train.yaml"
DEFAULT_ARTIFACTS_DIR = ML_ROOT / "artifacts"


@dataclass(frozen=True)
class PreprocessConfig:
    sample_rate: int = 1000
    epoch_samples: int = 3000
    bandpass_low: float = 0.5
    bandpass_high: float = 50.0
    filter_order: int = 4
    # ``sample_rate`` is nominal (see labels.py): epochs are 30 s. The model consumes the same
    # window decimated to ``model_rate``; 250 Hz keeps every band up to the
    # 50 Hz low-pass and is ~4x cheaper on CPU.
    model_rate: int = 250

    def __post_init__(self) -> None:
        if self.epoch_samples <= 0 or self.sample_rate <= 0:
            raise ValueError("sample_rate and epoch_samples must be positive")
        if not 0 < self.model_rate <= self.sample_rate:
            raise ValueError("model_rate must be between 1 and sample_rate")
        if self.bandpass_high >= self.model_rate / 2:
            raise ValueError("bandpass_high must stay below the model Nyquist rate")


@dataclass(frozen=True)
class ModelConfig:
    embed_dim: int = 128
    gru_hidden: int = 96
    context_epochs: int = 15
    dropout: float = 0.2
    num_classes: int = 5

    def __post_init__(self) -> None:
        if self.context_epochs % 2 != 1 or not 11 <= self.context_epochs <= 21:
            raise ValueError("context_epochs must be odd and between 11 and 21")


@dataclass(frozen=True)
class TrainConfig:
    seed: int = 1337
    batch_size: int = 64
    max_epochs: int = 30
    learning_rate: float = 1e-3
    weight_decay: float = 1e-2
    label_smoothing: float = 0.05
    class_weighting: bool = True
    patience: int = 6
    grad_clip: float = 1.0
    num_threads: int = 4
    # Augmentation operates on model-rate samples (default 250 Hz), so 64
    # samples is roughly the 0.25 s shift used in the paper-inspired setup.
    time_shift_samples: int = 64
    amplitude_scale: float = 0.1
    noise_std: float = 0.05
    # Take every Nth epoch when building training batches (validation and test
    # always use every epoch). Keeps CPU training tractable.
    train_stride: int = 1


@dataclass(frozen=True)
class InferenceConfig:
    # Raw argmax is the default serving mode. Viterbi smoothing remains
    # available through ``inference.smoothing: true`` or ML_PREDICTION_MODE.
    smoothing: bool = False
    temperature: bool = True
    batch_size: int = 128
    seed: int = 1337


@dataclass(frozen=True)
class AppConfig:
    version: str = "temporal-v1"
    artifacts_dir: Path = DEFAULT_ARTIFACTS_DIR
    preprocess: PreprocessConfig = field(default_factory=PreprocessConfig)
    model: ModelConfig = field(default_factory=ModelConfig)
    train: TrainConfig = field(default_factory=TrainConfig)
    inference: InferenceConfig = field(default_factory=InferenceConfig)


def _merge_dataclass(cls: type, values: dict[str, Any] | None) -> Any:
    if not values:
        return cls()
    known = {item.name for item in fields(cls)}
    unknown = set(values) - known
    if unknown:
        raise ValueError(f"Unknown {cls.__name__} keys: {sorted(unknown)}")
    return cls(**values)


def load_config(path: str | Path | None = None) -> AppConfig:
    """Load YAML configuration, falling back to defaults.

    ``ML_MODEL_VERSION`` and ``ML_ARTIFACTS_DIR`` override the YAML values so
    deployments do not need to edit a file.
    """

    config_path = Path(path) if path else DEFAULT_CONFIG_PATH
    values: dict[str, Any] = {}
    if config_path.exists():
        import yaml

        loaded = yaml.safe_load(config_path.read_text(encoding="utf-8")) or {}
        if not isinstance(loaded, dict):
            raise ValueError(f"{config_path} must contain a YAML mapping")
        values = loaded

    artifacts_dir = Path(
        os.getenv("ML_ARTIFACTS_DIR")
        or values.get("artifacts_dir")
        or DEFAULT_ARTIFACTS_DIR
    )
    if not artifacts_dir.is_absolute():
        artifacts_dir = (ML_ROOT / artifacts_dir).resolve()

    inference_values = dict(values.get("inference") or {})
    prediction_mode = os.getenv("ML_PREDICTION_MODE", "").strip().lower()
    if prediction_mode in {"raw", "smoothed"}:
        inference_values["smoothing"] = prediction_mode == "smoothed"
    elif prediction_mode:
        raise ValueError("ML_PREDICTION_MODE must be 'raw' or 'smoothed'")

    return AppConfig(
        version=os.getenv("ML_MODEL_VERSION") or str(values.get("version", "temporal-v1")),
        artifacts_dir=artifacts_dir,
        preprocess=_merge_dataclass(PreprocessConfig, values.get("preprocess")),
        model=_merge_dataclass(ModelConfig, values.get("model")),
        train=_merge_dataclass(TrainConfig, values.get("train")),
        inference=_merge_dataclass(InferenceConfig, inference_values),
    )


def config_dict(config: AppConfig) -> dict[str, Any]:
    """Serialise config without leaking machine-specific absolute paths."""

    data = asdict(config)
    try:
        relative = config.artifacts_dir.resolve().relative_to(ML_ROOT)
        data["artifacts_dir"] = relative.as_posix()
    except (ValueError, OSError):
        data["artifacts_dir"] = config.artifacts_dir.name or str(config.artifacts_dir)
    return data
