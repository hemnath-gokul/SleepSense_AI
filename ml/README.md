# SleepSense ML service

FastAPI inference service for 30-second EEG sleep-stage classification and
sleep-report generation. The HTTP contract is unchanged from the original
service; Phase 5 only adds fields and endpoints.

```
POST /predict               {"file_path"}                + ?page&page_size
POST /predict-upload        multipart file              + ?page&page_size
POST /generate_sleep_report {"predictions": [0,1,2,...]}
POST /explain               {"file_path", "epoch_index"}   (new)
GET  /health
```

Supported inputs for public/untrusted uploads are `.sseeg` (the safe SleepSense
container described below), `.npy` arrays, and single-channel EDF/EDF+ files.
Legacy `.pt` bundles are torch pickles and are accepted only by the offline
conversion tool, or by an internal service token when both `ML_TRUSTED_MODE=true`
and `ML_ALLOW_LEGACY_PICKLE=true`. Two `.pt` formats are supported by that
trusted path: an array of `(epochs, 3000)` 30-second epochs, or a continuous
signal.

## Layout

```
api.py                 thin FastAPI layer (contract lives here)
sleepsense/config.py   typed YAML config + env overrides
sleepsense/labels.py   class names, stage codes, and epoch timing
sleepsense/preproc*    band-pass, z-score, 250 Hz decimation, band powers
sleepsense/edf.py      dependency-free EDF/EDF+ reader/writer
sleepsense/safe_format.py  .sseeg v1 reader/writer with strict schema
sleepsense/limits.py   upload/epoch/duration limits
sleepsense/security.py auth, path confinement, rate limiting, inference guard
sleepsense/data.py     discovery, dedupe (SHA-256), windowing
sleepsense/models.py   TemporalSleepNet (+ legacy CNN_LSTM)
sleepsense/runtime.py  lazy backends: ONNX -> Torch -> legacy -> heuristic
sleepsense/postprocess.py  transition matrix + Viterbi smoothing
sleepsense/calibration.py  temperature scaling
sleepsense/metrics.py  per-stage metrics, 30 s AASM grouping
sleepsense/explain.py  Grad-CAM epoch importance
sleepsense/report.py   Gemini + deterministic fallback
sleepsense/train.py    training + leave-one-recording-out evaluation
sleepsense/export.py   checkpoint -> ONNX with parity check
configs/train.yaml     architecture and training hyper-parameters
tools/convert_recording.py  trusted .pt/.edf/.npy -> .sseeg converter
tools/baseline_audit.py  dataset inventory used before training
audit/                 measured dataset/evaluation artifacts (JSON/Markdown)
tests/                 pytest suite
```

## Serving behaviour

* No network access is needed for inference. ONNX Runtime on CPU is the
  default once an artifact is installed; Torch is only imported when a Torch
  checkpoint or the legacy `.pth` fallback has to run.
* If no artifact exists the service can still answer in development: it loads
  the legacy CNN-LSTM weights, or the deterministic spectral heuristic.
  `/health` reports `backend` and `degraded: true` for both fallbacks. Set
  `ML_ALLOW_FALLBACK=false` (compose default) so `/health/ready` and every
  compute endpoint return `503` instead of silently downgrading.
* Model files are SHA-256 verified against `artifacts/manifest.json` before
  they load. A mismatch or truncation is fatal; it never falls through to a
  different backend.
* Predictions are computed once per recording and cached, then paged. The same
  epoch produces the same output regardless of `page` (the original service
  refit a `StandardScaler` per page, which changed predictions between pages).
* Raw argmax is the default serving mode. Viterbi smoothing is opt-in via
  `inference.smoothing: true` in the YAML or `ML_PREDICTION_MODE=smoothed`.
  The active mode is reported as `prediction_mode` in `/health` and every
  `/predict` response; `raw_predictions` is always included.
* `/generate_sleep_report` never fails on a missing key, quota, or API error:
  it falls back to a deterministic clinical summary and reports
  `source: "fallback"`.
* Reports that mention electrical stimulation are never shown. New ones are
  replaced by the fallback; the Java API, the legacy Node API and the web app
  hide saved ones behind a notice without changing the stored record. The check
  matches wording, not meaning: unusual phrasing, misspellings and other
  languages can get through, and harmless text using the same words is hidden.
  The pattern is copied in `report.py`, `ReportSafety.java` and both
  `reportSafety` files; change all four together.

### Response fields

Legacy fields are unchanged: `predictions`, `labeled_preds`, `label_frequency`,
`page`, `page_size`, `total_trials`, `samples`.

Phase 5 additions (safe for existing clients):

| field | meaning |
| --- | --- |
| `model_version` | active checkpoint version or fallback name |
| `inference_backend` | `onnx`, `torch`, `legacy`, `heuristic` |
| `prediction_mode` | active mode: `raw` (default) or `smoothed` |
| `temperature`, `smoothed` | calibration value / whether Viterbi ran |
| `raw_predictions` | argmax before smoothing (always present) |
| `confidence`, `probabilities` | calibrated per-epoch probabilities |
| `class_labels` | class order for the probability matrix |
| `all_predictions` | stages for the whole recording, whatever `page` was requested |
| `total_label_frequency` | minutes per stage for the whole recording |

`/health` adds `model_version`, `backend`, `model_loaded`, `artifact`,
`checksum_verified`, `manifest_present`, `fallback_allowed`,
`allowed_backends`, `prediction_mode`, `smoothing`, `artifact_smoothing`,
`context_epochs`, `temperature`, `input_sample_rate`, `input_epoch_samples`,
`epoch_seconds`, `degraded`, `supported_formats`, the security policy
(`auth_mode`, `auth_required`, `path_input_enabled`, `legacy_pickle_enabled`,
`fallback_allowed`), and the active limits. `/health/live` is a liveness probe;
`/health/ready` actually loads the backend and returns `503` when the loaded
backend is not allowed in production.

`/generate_sleep_report` adds `source` and `report_model`.

Uploads are bounded by `ML_MAX_UPLOAD_MB` (default 64), `ML_MAX_EPOCHS`
(default 20,000), and `ML_MAX_RECORDING_HOURS` (default 24) and return `413`
when exceeded; empty uploads return `400`, unsupported types `415`. Compute
endpoints are rate-limited (`ML_RATE_LIMIT_PER_MINUTE`, `429`) and run under a
wall-clock timeout and concurrency cap (`ML_INFERENCE_TIMEOUT_SECONDS` → `504`,
`ML_MAX_CONCURRENT_REQUESTS` → `503` when saturated).

## Safe upload format (`.sseeg` v1)

`.sseeg` is a boring, non-executable container: an 8-byte magic
(`SSEEGv1\n`), a little-endian `uint32` header length, a small UTF-8 JSON
header, and raw little-endian `float32` samples. The v1 schema requires exactly
`sample_rate_hz=1000`, `epoch_samples=3000`, `channels=1`, `dtype="float32"`,
and a `(epochs, 3000)` shape. Unknown/missing keys, trailing bytes, non-finite
samples, and oversized payloads are rejected before allocation.

Convert trusted local data once:

```powershell
$env:PYTHONPATH="ml"
ml/myenv/Scripts/python.exe -m tools.convert_recording `
  --input backend/uploads/night.pt --output ml/uploads/night.sseeg
```

Public HTTP callers may upload `.sseeg`, `.npy` (no pickle), or `.edf` only.
The `{"file_path"}` form of `/predict` and `/explain` is confined to
`ML_UPLOAD_ROOT`, rejects symlinks and `..` escapes, and is never available to
a user bearer token.

## Authentication

`ML_AUTH_MODE` selects the policy:

| value | accepted credential |
| --- | --- |
| `none` | none (local dev only) |
| `token` | `X-Internal-Token` matching `ML_INTERNAL_TOKEN` |
| `jwt` | `Authorization: Bearer <HS256 JWT>` signed with the SHA-256 digest of `JWT_SECRET` (same derivation as the Java API) |
| `any` | either (recommended for a shared deployment) |

`/health`, `/health/live`, and `/health/ready` stay public. Browser calls use a
user JWT; the Java backend uses the internal token. A user JWT is rejected for
path-based requests (`403`) so it can never read arbitrary server files.

## Training

Data is not committed. Put labelled recordings in `backend/uploads` (or pass
`--data`), then:

```powershell
# CPU-only torch first (Windows/macOS/Linux)
ml/myenv/Scripts/python.exe -m pip install --index-url https://download.pytorch.org/whl/cpu torch
ml/myenv/Scripts/python.exe -m pip install -r ml/requirements-train.txt

# Honest leave-one-recording-out evaluation (each test night is unseen)
$env:PYTHONPATH="ml"
ml/myenv/Scripts/python.exe -m sleepsense.train --loro `
  --data backend/uploads --epochs 24 --train-stride 2 --threads 8 `
  --loro-output ml/audit/loro-report.json --output ml/runs/loro

# Resume an interrupted LORO run: finished folds are reused, not retrained
ml/myenv/Scripts/python.exe -m sleepsense.train --loro --resume `
  --data backend/uploads --epochs 24 --train-stride 2 --threads 8 `
  --loro-output ml/audit/loro-report.json --output ml/runs/loro

# Deployment checkpoint: one held-out night for early stopping + calibration
ml/myenv/Scripts/python.exe -m sleepsense.train `
  --data backend/uploads --train-stride 1 --version temporal-v1
```

Training writes `artifacts/<version>.pt`, `.onnx`, `.json` metadata, and
`manifest.json` (the active pointer plus the size/SHA-256 of every versioned
file). Each recording is deduplicated by SHA-256 and splits are by recording,
never by epoch. Early stopping and temperature fitting use a recording that is
not in the test fold.

### Artifact delivery

The `.pt` and `.onnx` binaries are **not committed**. A fresh clone installs
the exact pinned bytes from a release directory or a local bundle, then verifies
them before serving:

```bash
# 1. Publish temporal-v1.pt, temporal-v1.onnx, temporal-v1.json and
#    manifest.json as release assets (or copy them to a shared directory).

# 2. Download + verify (or use --source-dir for an offline bundle)
PYTHONPATH=ml python ml/tools/fetch_artifacts.py \
  --dir ml/artifacts \
  --base-url https://github.com/OWNER/REPO/releases/download/temporal-v1

# 3. Pre-flight check (also suitable for CI)
PYTHONPATH=ml python ml/tools/verify_artifacts.py --dir ml/artifacts
```

`manifest.json` is committed so reviewers can see the expected hashes. Only the
trained artifacts are ignored by git. If you retrain, regenerate it:

```bash
PYTHONPATH=ml python ml/tools/build_manifest.py --dir ml/artifacts --version temporal-v1
```

At runtime `ML_VERIFY_ARTIFACTS=true` (default) checks size and SHA-256 before
loading. `ML_REQUIRE_ARTIFACT_MANIFEST=true` additionally rejects any trained
artifact that is not pinned; compose sets both, along with
`ML_ALLOW_FALLBACK=false`, so a missing or corrupt model makes the container
unhealthy instead of silently serving the heuristic.

### Model

`TemporalSleepNet`: 4 strided Conv1d+GELU blocks (15/7/5/3 kernels) encode one
30 s epoch (3000 samples @ 100 Hz, decimated to 750 samples) into a
128-d embedding; a bidirectional GRU reads 15 neighbouring epochs; the centre
epoch is classified. 214,885 parameters. See `MODEL_CARD.md` for metrics,
limitations, and intended use.

## Tests

```powershell
$env:PYTHONPATH="ml"
ml/myenv/Scripts/python.exe -m pytest ml -q
```

The suite covers preprocessing determinism/page-independence, EDF round-trip,
`.pt`/`.npy` loaders and dedupe, Viterbi, calibration, metrics, AASM grouping,
report fallback, the HTTP contract, ONNX/Torch parity, runtime fallback order,
and a short training/checkpoint run. Exact LORO numbers are not asserted
because they depend on private data; `ml/audit/loro-report.json` is the
measured source of truth.

## Docker

```bash
docker build -t sleepsense-ml ./ml
docker run --rm -p 8000:8000 --env-file ./ml/.env sleepsense-ml
```

The image runs as an unprivileged user, honours `$PORT`, serves
`/health/ready` as a container health check, and is built for CPU only. Install
the pinned artifacts into `ml/artifacts/` **before** `docker build`; the
binaries are copied into the image. Retrain, rebuild the manifest, and rebuild
to ship a new model.

> `ml/artifacts` ignores model binaries but commits `.gitkeep`, the version
> metadata, and `manifest.json`. This keeps the build context valid on a clean
> clone while still allowing `COPY artifacts ./artifacts`.

## Security notes

* Public endpoints never call `torch.load(weights_only=False)`. Legacy `.pt`
  pickles require the internal token plus `ML_TRUSTED_MODE=true` and
  `ML_ALLOW_LEGACY_PICKLE=true`; everything else uses `.sseeg`, `.npy`, or
  `.edf` with strict validation.
* `/predict` and `/explain` cannot read outside `ML_UPLOAD_ROOT`; symlinks and
  traversal are rejected. Path input can be disabled with
  `ML_ALLOW_PATH_INPUT=false`.
* Report generation and inference run under a wall-clock timeout and a bounded
  worker pool, so a slow file cannot starve `/health`.
* `GEMINI_API_KEY` and `ML_INTERNAL_TOKEN` are read from the environment and
  never logged. Report generation fails closed to the deterministic summary.
* No payloads, probabilities, or file contents are logged by the API.
* `.pt` input remains trusted-only by design; convert it offline with
  `tools/convert_recording.py` before exposing it to users.

## Data reality

The local dataset used for Phase 5 is 9 uploaded files, of which 7 are unique
nights (one exact duplicate group of three), totalling **8,163 unique 30-second
epochs (68 h)**. Stage counts: Wake 25.1%, N1 4.6%, N2 39.7%, N3 12.2%,
REM 18.4%. Evaluation is therefore file-wise (leave-one-recording-out); there
are no subject identifiers, so subject-wise cross-validation is not possible.
Reported metrics are measured on these nights and should not be presented as
clinical accuracy.

### Measured results

From `ml/audit/loro-report.json` (7 folds, complete):

| Protocol | Accuracy | Macro F1 | Kappa |
| --- | ---: | ---: | ---: |
| 30 s epochs, raw argmax (default served) | 0.6503 | 0.5871 | 0.5421 |
| 30 s epochs, Viterbi-smoothed (opt-in) | 0.6904 | 0.5704 | 0.5622 |
| 5 min majority, smoothed | 0.5958 | 0.2797 | 0.1458 |

Mean per-recording macro F1: 0.5679 ± 0.0657. N1 is the weak class (recall
0.045 after smoothing, 4.6% of epochs); smoothing raises accuracy/kappa but
lowers macro F1, and helps some nights while hurting others. That is why both
rows are published and raw argmax is the default rather than presenting the
smoothed row as a strict improvement. These are honest small-data numbers, not
clinical accuracy.
