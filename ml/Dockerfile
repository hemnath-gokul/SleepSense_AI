# CPU-only image: no CUDA, no build toolchain, non-root runtime.
FROM python:3.11-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    OMP_NUM_THREADS=4 \
    MKL_NUM_THREADS=4 \
    ML_NUM_THREADS=4

WORKDIR /app

# Runtime dependencies (ONNX serving path) plus CPU Torch for the legacy .pth
# fallback. Installing the CPU wheel first avoids the CUDA download.
COPY requirements.txt .
RUN pip install --no-cache-dir --index-url https://download.pytorch.org/whl/cpu torch \
    && pip install --no-cache-dir -r requirements.txt

# Only what serving needs: the app package, versioned model artifacts and the
# legacy checkpoint. Training code, tests, and local environments stay out.
COPY api.py ./
COPY sleepsense ./sleepsense
COPY configs ./configs
COPY cnn_lstm_model_weights.pth ./
COPY artifacts ./artifacts
# Fetch and verify the exact demo model bytes from the public release.
RUN python -c "from pathlib import Path; from sleepsense.artifacts import download_artifact, verify_directory; base = 'https://github.com/hemnath-gokul/SleepSense_AI/releases/download/temporal-v1-demo/'; names = ('temporal-v1.json', 'temporal-v1.onnx', 'temporal-v1.pt'); [download_artifact(n, base + n, Path('artifacts') / n) for n in names]; verify_directory(Path('artifacts'))"
RUN useradd --create-home --uid 10001 app \
    && chown -R app:app /app
USER app

EXPOSE 8000

HEALTHCHECK --interval=15s --timeout=10s --start-period=30s --retries=5 \
  CMD python -c "import os, urllib.request; port = os.getenv('PORT', '8000'); urllib.request.urlopen(f'http://127.0.0.1:{port}/health/ready')" || exit 1

CMD ["sh", "-c", "uvicorn api:app --host 0.0.0.0 --port ${PORT:-8000} --workers 1"]
