"""Lazy inference runtime with ONNX, Torch, legacy, and heuristic backends.

Torch is only imported when a Torch checkpoint actually has to run, so
``/health`` responds immediately even while the wheel is cold. The ONNX path is
the preferred CPU backend; the deterministic heuristic keeps the API usable
before a trained artifact is installed.
"""

from __future__ import annotations

import json
import logging
import os
import threading
from collections import OrderedDict
from dataclasses import dataclass
from pathlib import Path
from typing import Protocol

import numpy as np

from .artifacts import ArtifactError, read_manifest, verify_artifact
from .calibration import softmax
from .config import AppConfig, ModelConfig, load_config
from .data import window_matrix
from .labels import EPOCH_SECONDS, NUM_CLASSES, STAGE_NAMES, current_value, stage_name
from .postprocess import smooth, to_log
from .preprocessing import as_epoch_matrix, band_powers, model_epoch_samples, prepare_epochs
from .security import allow_fallback, allowed_backends

logger = logging.getLogger(__name__)

HEURISTIC_VERSION = "heuristic-v1"
LEGACY_VERSION = "legacy-cnn-lstm"
LEGACY_WEIGHTS = "cnn_lstm_model_weights.pth"
MANIFEST = "manifest.json"


@dataclass
class InferenceResult:
    predictions: np.ndarray
    probabilities: np.ndarray
    raw_predictions: np.ndarray
    logits: np.ndarray
    model_version: str
    backend: str
    temperature: float
    smoothed: bool

    def confidence(self) -> np.ndarray:
        if self.probabilities.size == 0:
            return np.zeros(0, dtype=np.float64)
        return self.probabilities[np.arange(len(self.predictions)), self.predictions]


def labeled_predictions(stages: np.ndarray) -> list[dict[str, str]]:
    return [{"Label": stage_name(int(stage)), "currentValue": current_value(int(stage))} for stage in stages]


def label_frequency(stages: np.ndarray) -> dict[str, float]:
    counts: dict[str, int] = {}
    for stage in np.asarray(stages, dtype=np.int64):
        name = stage_name(int(stage))
        counts[name] = counts.get(name, 0) + 1
    return {name: (value * EPOCH_SECONDS) / 60 for name, value in counts.items()}


def find_metadata_path(config: AppConfig) -> Path | None:
    """Resolve the active metadata JSON without importing torch."""

    directory = config.artifacts_dir
    if not directory.exists():
        return None
    manifest_path = directory / MANIFEST
    if manifest_path.exists():
        try:
            active = json.loads(manifest_path.read_text(encoding="utf-8")).get("active_version")
        except (OSError, ValueError):
            active = None
        if active:
            candidate = directory / f"{active}.json"
            if candidate.exists():
                return candidate
    preferred = directory / f"{config.version}.json"
    if preferred.exists():
        return preferred
    candidates = sorted(path for path in directory.glob("*.json") if path.name != MANIFEST)
    return candidates[-1] if candidates else None


def read_metadata(path: Path | None) -> dict[str, object]:
    if path is None:
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _model_config_from_metadata(metadata: dict[str, object], default: ModelConfig) -> ModelConfig:
    values = metadata.get("model")
    if not isinstance(values, dict):
        return default
    try:
        return ModelConfig(**values)
    except (TypeError, ValueError):
        return default


def _context_from(metadata: dict[str, object], model: ModelConfig) -> int:
    value = metadata.get("context_epochs")
    if isinstance(value, int) and value % 2 == 1:
        return value
    return model.context_epochs


def preferred_backend(config: AppConfig) -> str:
    override = os.getenv("ML_INFERENCE_BACKEND", "auto").strip().lower()
    if override and override != "auto":
        return override
    metadata_path = find_metadata_path(config)
    if metadata_path is not None:
        version = str(read_metadata(metadata_path).get("version") or metadata_path.stem)
        if (config.artifacts_dir / f"{version}.onnx").exists():
            return "onnx"
        if (config.artifacts_dir / f"{version}.pt").exists():
            return "torch"
    if (config.artifacts_dir.parent / LEGACY_WEIGHTS).exists():
        return "legacy"
    return "heuristic"


class _Backend(Protocol):
    kind: str
    version: str

    def predict_windows(self, windows: np.ndarray, batch_size: int) -> np.ndarray: ...

    def predict_epochs(self, epochs: np.ndarray, context: int, batch_size: int) -> np.ndarray: ...


class _TemporalBackendMixin:
    kind = "temporal"
    context: int = 15
    version: str = "unknown"

    def predict_epochs(self, epochs: np.ndarray, context: int, batch_size: int) -> np.ndarray:
        if len(epochs) == 0:
            return np.zeros((0, NUM_CLASSES), dtype=np.float32)
        centers = np.arange(len(epochs))
        logits = np.zeros((len(epochs), NUM_CLASSES), dtype=np.float32)
        for start in range(0, len(centers), max(int(batch_size), 1)):
            chunk = centers[start : start + max(int(batch_size), 1)]
            windows = window_matrix(epochs, chunk, context)
            logits[start : start + len(chunk)] = self.predict_windows(windows, batch_size)
        return logits


class TorchTemporalBackend(_TemporalBackendMixin):
    kind = "torch"

    def __init__(self, checkpoint: Path, metadata: dict[str, object], model_config: ModelConfig) -> None:
        import torch

        from .models import TemporalSleepNet

        self.torch = torch
        self.context = _context_from(metadata, model_config)
        self.version = str(metadata.get("version") or checkpoint.stem)
        torch.set_num_threads(int(os.getenv("ML_NUM_THREADS", "4")))
        self.model = TemporalSleepNet(_model_config_from_metadata(metadata, model_config))
        state = torch.load(checkpoint, map_location="cpu", weights_only=True)
        state_dict = state.get("state_dict", state) if isinstance(state, dict) else state
        self.model.load_state_dict(state_dict)
        self.model.eval()

    def predict_windows(self, windows: np.ndarray, batch_size: int) -> np.ndarray:
        outputs: list[np.ndarray] = []
        torch = self.torch
        with torch.no_grad():
            for start in range(0, len(windows), max(int(batch_size), 1)):
                batch = torch.from_numpy(
                    np.ascontiguousarray(windows[start : start + batch_size], dtype=np.float32)
                )
                outputs.append(self.model(batch).numpy())
        return np.concatenate(outputs, axis=0) if outputs else np.zeros((0, NUM_CLASSES), dtype=np.float32)


class OnnxTemporalBackend(_TemporalBackendMixin):
    kind = "onnx"

    def __init__(self, model_path: Path, metadata: dict[str, object], model_config: ModelConfig) -> None:
        import onnxruntime as ort

        self.context = _context_from(metadata, model_config)
        self.version = str(metadata.get("version") or model_path.stem)
        options = ort.SessionOptions()
        options.intra_op_num_threads = int(os.getenv("ML_NUM_THREADS", "4"))
        options.inter_op_num_threads = 1
        self.session = ort.InferenceSession(
            str(model_path), sess_options=options, providers=["CPUExecutionProvider"]
        )
        self.input_name = self.session.get_inputs()[0].name
        self.output_name = self.session.get_outputs()[0].name

    def predict_windows(self, windows: np.ndarray, batch_size: int) -> np.ndarray:
        outputs: list[np.ndarray] = []
        for start in range(0, len(windows), max(int(batch_size), 1)):
            batch = np.ascontiguousarray(windows[start : start + batch_size], dtype=np.float32)
            outputs.append(self.session.run([self.output_name], {self.input_name: batch})[0])
        return np.concatenate(outputs, axis=0) if outputs else np.zeros((0, NUM_CLASSES), dtype=np.float32)


class LegacyTorchBackend:
    kind = "legacy"
    version = LEGACY_VERSION
    context = 1

    def __init__(self, weights: Path) -> None:
        import torch

        from .models import CNN_LSTM

        self.torch = torch
        torch.set_num_threads(int(os.getenv("ML_NUM_THREADS", "4")))
        torch.serialization.add_safe_globals([CNN_LSTM])
        self.model = CNN_LSTM(1, NUM_CLASSES)
        state = torch.load(weights, map_location="cpu", weights_only=True)
        self.model.load_state_dict(state)
        self.model.eval()

    def predict_windows(self, windows: np.ndarray, batch_size: int) -> np.ndarray:
        # The legacy model consumed FFT magnitudes of single epochs.
        spectra = np.abs(np.fft.fft(np.asarray(windows, dtype=np.float64), axis=-1)).astype(np.float32)
        spectra = spectra[:, spectra.shape[1] // 2, :]  # centre epoch
        mean = spectra.mean(axis=-1, keepdims=True)
        std = spectra.std(axis=-1, keepdims=True)
        spectra = np.clip((spectra - mean) / (std + 1e-6), -8, 8)
        outputs: list[np.ndarray] = []
        with self.torch.no_grad():
            for start in range(0, len(spectra), max(int(batch_size), 1)):
                batch = self.torch.from_numpy(spectra[start : start + batch_size])[:, None, :]
                outputs.append(self.model(batch).numpy())
        return np.concatenate(outputs, axis=0) if outputs else np.zeros((0, NUM_CLASSES), dtype=np.float32)

    def predict_epochs(self, epochs: np.ndarray, context: int, batch_size: int) -> np.ndarray:
        if len(epochs) == 0:
            return np.zeros((0, NUM_CLASSES), dtype=np.float32)
        return self.predict_windows(epochs[:, None, :], batch_size)


class HeuristicBackend:
    kind = "heuristic"
    version = HEURISTIC_VERSION
    context = 1

    def __init__(self, config: AppConfig) -> None:
        self.config = config

    def predict_windows(self, windows: np.ndarray, batch_size: int) -> np.ndarray:
        centred = np.asarray(windows, dtype=np.float32)
        if centred.ndim == 3:
            centred = centred[:, centred.shape[1] // 2, :]
        return self._logits(centred)

    def predict_epochs(self, epochs: np.ndarray, context: int, batch_size: int) -> np.ndarray:
        return self._logits(epochs)

    def _logits(self, epochs: np.ndarray) -> np.ndarray:
        powers = band_powers(epochs, self.config.preprocess.model_rate).astype(np.float64)
        ratios = powers / (powers.sum(axis=1, keepdims=True) + 1e-9)
        delta, theta, alpha, sigma, beta = (ratios[:, index] for index in range(5))
        scores = np.stack(
            [
                alpha + 0.8 * beta - 0.5 * delta,          # Wake
                theta - 0.5 * alpha,                        # N1
                sigma + 0.3 * theta - 0.4 * delta,          # N2
                delta - 0.7 * alpha - 0.3 * sigma,          # N3
                theta + 0.2 * alpha - 0.8 * delta - 0.4 * sigma,  # REM
            ],
            axis=1,
        )
        logits = np.zeros((len(epochs), NUM_CLASSES), dtype=np.float32)
        logits[np.arange(len(epochs)), np.argmax(scores, axis=1)] = 3.0
        return logits + (ratios * 0.5).astype(np.float32)


class Predictor:
    """Thread-safe, lazily initialised prediction facade."""

    def __init__(self, config: AppConfig | None = None) -> None:
        self.config = config or load_config()
        self._backend: _Backend | None = None
        self._backend_lock = threading.RLock()
        self._cache: OrderedDict[str, np.ndarray] = OrderedDict()
        self._cache_lock = threading.Lock()
        self._metadata_path = find_metadata_path(self.config)
        self._manifest = read_manifest(self.config.artifacts_dir)
        self._verified: dict[str, str] = {}
        self._metadata = read_metadata(self._metadata_path)
        if self._metadata_path is not None:
            digest = verify_artifact(
                self._metadata_path, self.config.artifacts_dir, required=False
            )
            if digest:
                self._verified[self._metadata_path.name] = digest

    # ---- discovery -----------------------------------------------------
    def describe(self) -> dict[str, object]:
        metadata = self._metadata
        backend = preferred_backend(self.config)
        if backend == "heuristic":
            version = HEURISTIC_VERSION
        elif backend == "legacy":
            version = LEGACY_VERSION
        else:
            version = str(metadata.get("version") or self.config.version)
        resolved = self._backend.kind if self._backend is not None else backend
        trained = backend in ("torch", "onnx")
        artifact = f"{version}.{'onnx' if backend == 'onnx' else 'pt'}" if trained else None
        artifact_smoothing = bool(metadata.get("smoothing", False)) if trained else False
        smoothing_active = bool(
            trained
            and self.config.inference.smoothing
            and artifact_smoothing
            and isinstance(metadata.get("transitions"), list)
        )
        return {
            "model_version": version,
            "backend": resolved,
            "model_loaded": self._backend is not None,
            "artifact": artifact,
            "checksum_verified": self._verified.get(artifact) if artifact else None,
            "manifest_present": self._manifest is not None,
            "fallback_allowed": allow_fallback(),
            "allowed_backends": sorted(allowed_backends()),
            "prediction_mode": "smoothed" if smoothing_active else "raw",
            "smoothing": smoothing_active,
            "artifact_smoothing": artifact_smoothing,
            "context_epochs": _context_from(metadata, self.config.model) if trained else 1,
            "temperature": float(metadata.get("temperature") or 1.0),
            "input_sample_rate": self.config.preprocess.model_rate,
            "input_epoch_samples": model_epoch_samples(self.config.preprocess),
            "epoch_seconds": float(EPOCH_SECONDS),
        }

    def _verify(self, path: Path, *, required: bool = True) -> str:
        digest = verify_artifact(path, self.config.artifacts_dir, required=required)
        if digest:
            self._verified[path.name] = digest
        return digest

    def _build_backend(self) -> _Backend:
        backend = preferred_backend(self.config)
        metadata = self._metadata
        version = str(metadata.get("version") or self.config.version)
        artifacts = self.config.artifacts_dir

        if backend == "onnx":
            model_path = artifacts / f"{version}.onnx"
            if model_path.is_file():
                self._verify(model_path)
                try:
                    return OnnxTemporalBackend(model_path, metadata, self.config.model)
                except ArtifactError:
                    raise
                except Exception as error:  # pragma: no cover - depends on local wheels
                    logger.warning("ONNX backend unavailable (%s); trying Torch", error)
            else:
                logger.warning("ONNX artifact %s is missing; trying Torch", model_path.name)
            backend = "torch"
        if backend == "torch":
            model_path = artifacts / f"{version}.pt"
            if model_path.is_file():
                self._verify(model_path)
                try:
                    return TorchTemporalBackend(model_path, metadata, self.config.model)
                except ArtifactError:
                    raise
                except Exception as error:  # pragma: no cover - depends on local wheels
                    logger.warning("Torch checkpoint unavailable (%s); trying legacy", error)
            else:
                logger.warning("Torch artifact %s is missing; trying legacy", model_path.name)
            backend = "legacy"
        if backend == "legacy":
            weights = artifacts.parent / LEGACY_WEIGHTS
            if weights.exists():
                try:
                    self._verify(weights, required=False)
                    return LegacyTorchBackend(weights)
                except ArtifactError:
                    raise
                except Exception as error:  # pragma: no cover
                    logger.warning("Legacy weights unavailable (%s)", error)
        logger.warning("No trained model artifact is available; using the heuristic backend")
        return HeuristicBackend(self.config)

    def _ensure_backend(self) -> _Backend:
        if self._backend is None:
            with self._backend_lock:
                if self._backend is None:
                    self._backend = self._build_backend()
        return self._backend

    def ready(self) -> tuple[bool, str | None]:
        """Load the backend and report whether it is production-ready.

        A corrupt artifact raises ``ArtifactIntegrityError`` and is never
        downgraded to a fallback. A missing artifact may still use the
        heuristic in development, but only when ``ML_ALLOW_FALLBACK`` is on and
        the backend is listed in ``ML_ALLOWED_BACKENDS``.
        """

        try:
            backend = self._ensure_backend()
        except ArtifactError as error:
            return False, str(error)
        except Exception as error:  # pragma: no cover - defensive
            logger.exception("model backend failed to load")
            return False, f"model backend failed to load: {error}"
        if backend.kind in allowed_backends():
            return True, None
        if allow_fallback():
            return True, f"using fallback backend {backend.kind}"
        return False, f"backend {backend.kind} is not allowed in production"

    # ---- prediction ----------------------------------------------------
    def predict_epochs(self, epochs: np.ndarray, cache_key: str | None = None) -> InferenceResult:
        matrix = as_epoch_matrix(epochs)
        prepared = prepare_epochs(matrix, self.config.preprocess)
        logits = self._logits(prepared, cache_key)

        metadata = self._metadata
        temperature = 1.0
        if self.config.inference.temperature:
            temperature = float(metadata.get("temperature") or 1.0)
        transitions = metadata.get("transitions")
        transition_log = None
        smoothing = False
        if self.config.inference.smoothing and isinstance(transitions, list):
            try:
                matrix_transitions = np.asarray(transitions, dtype=np.float64)
                if matrix_transitions.shape == (NUM_CLASSES, NUM_CLASSES):
                    transition_log = to_log(matrix_transitions)
                    smoothing = True
            except (TypeError, ValueError):
                transition_log = None

        predictions, probabilities = smooth(logits, transition_log, temperature)
        raw = np.argmax(softmax(logits, 1.0), axis=-1)
        backend = self._ensure_backend()
        return InferenceResult(
            predictions=predictions,
            probabilities=probabilities,
            raw_predictions=raw,
            logits=logits,
            model_version=backend.version,
            backend=backend.kind,
            temperature=temperature,
            smoothed=smoothing,
        )

    def _logits(self, prepared: np.ndarray, cache_key: str | None) -> np.ndarray:
        if cache_key:
            with self._cache_lock:
                cached = self._cache.get(cache_key)
                if cached is not None:
                    self._cache.move_to_end(cache_key)
                    return cached
        backend = self._ensure_backend()
        logits = backend.predict_epochs(prepared, backend.context, self.config.inference.batch_size)
        if cache_key:
            with self._cache_lock:
                self._cache[cache_key] = logits
                while len(self._cache) > 4:
                    self._cache.popitem(last=False)
        return logits

    # ---- explainability ------------------------------------------------
    def explain(self, epochs: np.ndarray, epoch_index: int) -> dict[str, object]:
        matrix = as_epoch_matrix(epochs)
        if not 0 <= epoch_index < len(matrix):
            raise IndexError(f"epoch_index must be in 0-{len(matrix) - 1}")
        prepared = prepare_epochs(matrix, self.config.preprocess)
        backend = self._ensure_backend()
        context = backend.context
        window = window_matrix(prepared, np.asarray([epoch_index]), context)[0]
        baseline_logits = backend.predict_windows(window[None, ...], 1)
        target = int(np.argmax(baseline_logits[0]))
        baseline_probability = float(softmax(baseline_logits, 1.0)[0, target])

        importances = np.zeros(context, dtype=np.float64)
        if context > 1:
            occluded = np.repeat(window[None, ...], context, axis=0)
            for offset in range(context):
                occluded[offset, offset, :] = 0.0
            occluded_logits = backend.predict_windows(occluded, max(context, 1))
            occluded_probabilities = softmax(occluded_logits, 1.0)[:, target]
            importances = np.clip(baseline_probability - occluded_probabilities, 0.0, None)
        total = importances.sum()
        if total <= 0:
            importances = np.full(context, 1.0 / context)
        else:
            importances = importances / total
        return {
            "epoch_index": epoch_index,
            "predicted_stage": stage_name(target),
            "probability": round(baseline_probability, 4),
            "context_epochs": context,
            "context_offsets": list(range(-(context // 2), context // 2 + 1)),
            "importance": [round(float(value), 6) for value in importances],
            "method": "occlusion" if context > 1 else "single-epoch",
            "inference_backend": backend.kind,
        }


_PREDICTOR: Predictor | None = None
_PREDICTOR_LOCK = threading.Lock()


def get_predictor(config: AppConfig | None = None) -> Predictor:
    global _PREDICTOR
    if _PREDICTOR is None:
        with _PREDICTOR_LOCK:
            if _PREDICTOR is None:
                _PREDICTOR = Predictor(config)
    return _PREDICTOR


def reset_predictor() -> None:
    global _PREDICTOR
    with _PREDICTOR_LOCK:
        _PREDICTOR = None


def model_status() -> dict[str, object]:
    return get_predictor().describe()
