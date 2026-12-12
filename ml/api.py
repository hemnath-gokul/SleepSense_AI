"""SleepSense inference API.

Public contract (kept backward-compatible; new fields are additive):

* ``GET /health``
* ``POST /predict``            ``{file_path}`` + ``page``/``page_size``
* ``POST /predict-upload``     multipart ``file`` + ``page``/``page_size``
* ``POST /generate_sleep_report`` ``{predictions}``
* ``POST /explain``            ``{file_path, epoch_index}`` (new)
* ``GET /health/live``         liveness probe
* ``GET /health/ready``        readiness probe (503 without a production model)

Security posture:

* ``.sseeg``/``.npy``/``.edf`` are the only public upload formats.
* Legacy ``.pt`` pickle bundles require an internal service token plus the
  explicit trusted-mode flags.
* ``file_path`` input is only available to an internal service token and is
  confined to ``ML_UPLOAD_ROOT``.
* Compute endpoints are authenticated, rate-limited, and time-limited.

Heavy libraries are imported lazily by :mod:`sleepsense.runtime`, so the
process binds ``/health`` before torch loads.
"""

from __future__ import annotations

import logging
import os
from pathlib import Path

import numpy as np
from fastapi import Depends, FastAPI, File, HTTPException, Request, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from pydantic import BaseModel

from sleepsense.config import load_config
from sleepsense.data import (
    PUBLIC_EXTENSIONS,
    Recording,
    UnsupportedRecordingError,
    load_recording,
    load_recording_bytes,
)
from sleepsense.labels import STAGE_NAMES
from sleepsense.limits import LimitError, load_limits
from sleepsense.report import fallback_report, generate_report
from sleepsense.runtime import (
    HEURISTIC_VERSION,
    get_predictor,
    label_frequency,
    labeled_predictions,
    model_status,
)
from sleepsense.safe_format import SafeFormatError
from sleepsense.security import (
    AuthContext,
    InferenceBusy,
    InferenceGuard,
    InferenceTimeout,
    RateLimitMiddleware,
    SecurityError,
    allow_fallback,
    allow_legacy_pickle,
    allow_path_input,
    allowed_backends,
    authenticate,
    resolve_recording_path,
    security_status,
    trusted_mode,
)

try:  # optional local convenience: load ml/.env and the repo root .env
    from dotenv import load_dotenv

    _here = os.path.dirname(os.path.abspath(__file__))
    load_dotenv(os.path.join(_here, ".env"))
    load_dotenv()
except ImportError:  # dotenv is optional in minimal deployments
    pass

logger = logging.getLogger(__name__)
CONFIG = load_config()
GUARD = InferenceGuard()

app = FastAPI(title="SleepSense ML API")


def _origins() -> list[str]:
    raw = os.getenv("ALLOWED_ORIGINS", "*").strip()
    if not raw or raw == "*":
        if os.getenv("ML_ALLOW_PUBLIC_CORS", "true").strip().lower() in {"0", "false", "no", "off"}:
            return []
        return ["*"]
    return [origin.strip() for origin in raw.split(",") if origin.strip()]


_origins_value = _origins()
app.add_middleware(
    CORSMiddleware,
    allow_origins=_origins_value,
    allow_credentials=_origins_value != ["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)
app.add_middleware(RateLimitMiddleware)


class EEGInput(BaseModel):
    file_path: str


class ExplainInput(BaseModel):
    file_path: str
    epoch_index: int = 0


class SleepReportInput(BaseModel):
    predictions: list[int]


def _max_upload_bytes() -> int:
    return load_limits().max_bytes


async def _read_upload(file: UploadFile) -> bytes:
    limits = load_limits()
    declared = getattr(file, "size", None)
    if declared is not None and declared > limits.max_bytes:
        raise HTTPException(
            status_code=413,
            detail=f"Uploaded file exceeds ML_MAX_UPLOAD_MB ({limits.max_megabytes} MB)",
        )
    chunks: list[bytes] = []
    size = 0
    while True:
        chunk = await file.read(1024 * 1024)
        if not chunk:
            break
        size += len(chunk)
        if size > limits.max_bytes:
            raise HTTPException(
                status_code=413,
                detail=f"Uploaded file exceeds ML_MAX_UPLOAD_MB ({limits.max_megabytes} MB)",
            )
        chunks.append(chunk)
    return b"".join(chunks)


def _production_ready(status: dict[str, object] | None = None) -> bool:
    current = status if status is not None else model_status()
    backend = str(current.get("backend") or "").lower()
    return backend in allowed_backends()


def _model_available(status: dict[str, object] | None = None) -> bool:
    return _production_ready(status) or allow_fallback()


def _prediction_mode(status: dict[str, object] | None = None) -> str:
    current = status if status is not None else model_status()
    mode = str(current.get("prediction_mode") or "").lower()
    if mode in {"raw", "smoothed"}:
        return mode
    return "smoothed" if bool(current.get("smoothing")) else "raw"


def _http_error(error: Exception) -> HTTPException:
    if isinstance(error, HTTPException):
        return error
    if isinstance(error, SecurityError):
        return HTTPException(status_code=error.status_code, detail=error.detail)
    if isinstance(error, UnsupportedRecordingError):
        return HTTPException(status_code=415, detail=str(error))
    if isinstance(error, LimitError):
        return HTTPException(status_code=413, detail=str(error))
    if isinstance(error, FileNotFoundError):
        return HTTPException(status_code=404, detail=str(error))
    if isinstance(error, SafeFormatError):
        return HTTPException(status_code=400, detail=str(error))
    return HTTPException(status_code=400, detail=str(error))


@app.exception_handler(SecurityError)
async def _security_error_handler(_request: Request, error: SecurityError) -> JSONResponse:
    return JSONResponse(status_code=error.status_code, content={"detail": error.detail})


@app.get("/health")
async def health():
    status = model_status()
    production_ready = _production_ready(status)
    available = _model_available(status)
    limits = load_limits()
    return {
        "status": "ok" if available else "degraded",
        **status,
        "ready": available,
        "degraded": not production_ready,
        "prediction_mode": _prediction_mode(status),
        "supported_formats": list(PUBLIC_EXTENSIONS),
        "legacy_formats": [".pt"],
        "limits": {
            "max_upload_mb": limits.max_megabytes,
            "max_epochs": limits.max_epochs,
            "max_recording_seconds": limits.max_seconds,
        },
        **security_status(),
    }


@app.get("/health/live")
async def health_live():
    return {"status": "ok"}


@app.get("/health/ready")
async def health_ready():
    predictor = get_predictor()
    status = predictor.describe()
    available, reason = predictor.ready()
    if available:
        return {
            "status": "ok",
            "ready": True,
            "model_version": status.get("model_version"),
            "backend": status.get("backend"),
            "prediction_mode": _prediction_mode(status),
            "checksum_verified": status.get("checksum_verified"),
            "fallback": reason or "none",
        }
    return JSONResponse(
        status_code=503,
        content={
            "status": "degraded",
            "ready": False,
            "reason": reason or "No production model artifact is loaded",
            "model_version": status.get("model_version"),
            "backend": status.get("backend"),
        },
    )


def _recording_for_path(file_path: str, auth: AuthContext) -> Recording:
    if not allow_path_input():
        raise HTTPException(status_code=403, detail="file_path input is disabled")
    if auth.method == "jwt":
        raise HTTPException(
            status_code=403,
            detail="Bearer tokens cannot supply a server file path; upload the file instead",
        )
    if auth.method not in {"none", "token"}:
        raise HTTPException(status_code=403, detail="file_path input is not allowed")

    limits = load_limits()
    try:
        path = resolve_recording_path(file_path, limits)
    except SecurityError as error:
        raise _http_error(error) from error

    trusted = auth.is_internal and trusted_mode() and allow_legacy_pickle()
    try:
        return load_recording(path, CONFIG.preprocess, trusted=trusted, limits=limits)
    except Exception as error:
        raise _http_error(error) from error


async def _predict_payload(recording: Recording, page: int, page_size: int) -> dict[str, object]:
    if page < 1 or page_size < 1:
        raise HTTPException(status_code=400, detail="page and page_size must be >= 1")
    predictor = get_predictor()
    ready, reason = predictor.ready()
    if not ready:
        raise HTTPException(
            status_code=503,
            detail=reason or "No production model artifact is loaded",
        )

    total_trials = len(recording)
    if page_size > total_trials:
        page_size = total_trials

    start = (page - 1) * page_size
    end = start + page_size
    if start >= total_trials:
        raise HTTPException(status_code=400, detail="Page number is too large")
    end = min(end, total_trials)

    try:
        result = await GUARD.run(
            predictor.predict_epochs, recording.samples, recording.digest
        )
    except InferenceTimeout as error:
        raise HTTPException(status_code=504, detail=str(error)) from error
    except InferenceBusy as error:
        raise HTTPException(status_code=503, detail=str(error)) from error
    except Exception as error:
        logger.exception("prediction failed")
        raise HTTPException(status_code=500, detail=f"prediction failed: {error}") from error

    page_predictions = result.predictions[start:end]
    page_probabilities = result.probabilities[start:end]
    page_confidence = result.confidence()[start:end]
    page_raw = result.raw_predictions[start:end]
    page_samples = recording.samples[start:end]

    return {
        "predictions": [int(value) for value in page_predictions],
        "labeled_preds": labeled_predictions(page_predictions),
        "label_frequency": label_frequency(page_predictions),
        "page": page,
        "page_size": page_size,
        "total_trials": total_trials,
        "samples": page_samples.tolist(),
        # Additive Phase 5 fields.
        "model_version": result.model_version,
        "inference_backend": result.backend,
        "temperature": result.temperature,
        "smoothed": result.smoothed,
        "prediction_mode": "smoothed" if result.smoothed else "raw",
        "raw_predictions": [int(value) for value in page_raw],
        "confidence": [round(float(value), 4) for value in page_confidence],
        "probabilities": [
            [round(float(probability), 4) for probability in row] for row in page_probabilities
        ],
        "class_labels": [STAGE_NAMES[index] for index in sorted(STAGE_NAMES)],
        # Whole-recording stages, independent of the requested waveform page.
        "all_predictions": [int(value) for value in result.predictions],
        "total_label_frequency": label_frequency(result.predictions),
    }


@app.post("/predict")
async def predict(
    data: EEGInput,
    page: int = 1,
    page_size: int = 5000,
    auth: AuthContext = Depends(authenticate),
):
    return await _predict_payload(_recording_for_path(data.file_path, auth), page, page_size)


@app.post("/predict-upload")
async def predict_upload(
    file: UploadFile = File(...),
    page: int = 1,
    page_size: int = 5000,
    auth: AuthContext = Depends(authenticate),
):
    contents = await _read_upload(file)
    if not contents:
        raise HTTPException(status_code=400, detail="Uploaded file is empty")

    suffix = Path(file.filename or "").suffix.lower()
    trusted = auth.is_internal and trusted_mode() and allow_legacy_pickle()
    if suffix == ".pt" and not trusted:
        raise HTTPException(
            status_code=415,
            detail="Legacy .pt uploads are disabled. Use .sseeg, .npy, or .edf.",
        )
    if suffix not in PUBLIC_EXTENSIONS and suffix != ".pt":
        raise HTTPException(
            status_code=415,
            detail="Unsupported recording type. Use .sseeg, .npy, or .edf.",
        )
    try:
        recording = load_recording_bytes(
            contents,
            file.filename or "upload.sseeg",
            CONFIG.preprocess,
            trusted=trusted,
            limits=load_limits(),
        )
    except Exception as error:
        raise _http_error(error) from error
    return await _predict_payload(recording, page, page_size)


@app.post("/explain")
async def explain(
    data: ExplainInput,
    auth: AuthContext = Depends(authenticate),
):
    recording = _recording_for_path(data.file_path, auth)
    predictor = get_predictor()
    ready, reason = predictor.ready()
    if not ready:
        raise HTTPException(
            status_code=503,
            detail=reason or "No production model artifact is loaded",
        )
    try:
        explanation = await GUARD.run(
            predictor.explain, recording.samples, int(data.epoch_index)
        )
    except IndexError as error:
        raise HTTPException(status_code=400, detail=str(error)) from error
    except InferenceTimeout as error:
        raise HTTPException(status_code=504, detail=str(error)) from error
    except InferenceBusy as error:
        raise HTTPException(status_code=503, detail=str(error)) from error
    except Exception as error:
        logger.exception("explanation failed")
        raise HTTPException(status_code=500, detail=f"explanation failed: {error}") from error
    explanation["model_version"] = predictor.describe().get(
        "model_version", HEURISTIC_VERSION
    )
    explanation["prediction_mode"] = _prediction_mode()
    return explanation


@app.post("/generate_sleep_report")
async def generate_sleep_report(
    data: SleepReportInput,
    auth: AuthContext = Depends(authenticate),
):
    if not data.predictions:
        raise HTTPException(status_code=400, detail="predictions must not be empty")
    max_epochs = load_limits().max_epochs
    if len(data.predictions) > max_epochs:
        raise HTTPException(
            status_code=413,
            detail=f"predictions exceeds ML_MAX_EPOCHS ({max_epochs})",
        )
    if any(value < 0 or value >= len(STAGE_NAMES) for value in data.predictions):
        raise HTTPException(status_code=400, detail="predictions must be stage ids 0-4")

    values = np.asarray(data.predictions, dtype=np.int64)
    try:
        return await GUARD.run(generate_report, values)
    except InferenceTimeout:
        return {
            "sleep_report": fallback_report(values),
            "source": "fallback-timeout",
            "report_model": "deterministic-fallback",
        }
