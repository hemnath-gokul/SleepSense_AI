"""Authentication, path confinement, rate limiting, and inference guards.

The ML service supports three authentication modes:

* ``none``  - local development only; no credentials are checked.
* ``token`` - service-to-service calls with ``X-Internal-Token``.
* ``jwt``   - browser calls with a Spring Boot-issued HS256 bearer token.
* ``any``   - either of the above (recommended for a shared deployment).

A user JWT is never allowed to supply a server filesystem path; only an
internal service token may use the legacy ``file_path`` endpoint, and even then
the path must resolve inside ``ML_UPLOAD_ROOT``.
"""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import os
import threading
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Literal

from fastapi import Request
from starlette.middleware.base import BaseHTTPMiddleware
from starlette.responses import JSONResponse

from .limits import LoadLimits, env_bool, env_int, load_limits

AuthMethod = Literal["none", "token", "jwt"]

PROTECTED_PATHS = {"/predict", "/predict-upload", "/explain", "/generate_sleep_report"}


class SecurityError(Exception):
    """An authentication or authorization failure with an HTTP status."""

    def __init__(self, detail: str, status_code: int = 401) -> None:
        super().__init__(detail)
        self.detail = detail
        self.status_code = status_code


class InferenceTimeout(Exception):
    """The inference watchdog expired."""


class InferenceBusy(Exception):
    """The concurrency guard could not admit the request in time."""


@dataclass(frozen=True)
class AuthContext:
    method: AuthMethod
    subject: str | None
    is_internal: bool


def auth_mode() -> str:
    mode = (os.getenv("ML_AUTH_MODE", "none").strip().lower() or "none")
    return mode if mode in {"none", "token", "jwt", "any"} else "none"


def auth_required() -> bool:
    return auth_mode() != "none"


def trusted_mode() -> bool:
    return env_bool("ML_TRUSTED_MODE", False)


def allow_legacy_pickle() -> bool:
    return env_bool("ML_ALLOW_LEGACY_PICKLE", False)


def allow_path_input() -> bool:
    return env_bool("ML_ALLOW_PATH_INPUT", True)


def allow_fallback() -> bool:
    return env_bool("ML_ALLOW_FALLBACK", True)


def allowed_backends() -> set[str]:
    raw = os.getenv("ML_ALLOWED_BACKENDS", "onnx,torch")
    return {item.strip().lower() for item in raw.split(",") if item.strip()}


def _internal_token() -> str:
    return os.getenv("ML_INTERNAL_TOKEN", "").strip()


def jwt_signing_key(secret: str) -> bytes:
    """Derive the HS256 key exactly as the Spring Boot ``JwtConfig`` does."""

    return hashlib.sha256(secret.encode("utf-8")).digest()


def _jwt_secret() -> str:
    secret = os.getenv("JWT_SECRET", "")
    return secret if secret.strip() else ""


def _decode_jwt(token: str) -> dict[str, object]:
    secret = _jwt_secret()
    if not secret:
        raise SecurityError("JWT_SECRET is not configured on the ML service", 503)
    try:
        import jwt  # PyJWT
    except ImportError as error:  # pragma: no cover - dependency is pinned
        raise SecurityError("JWT support is not installed", 503) from error

    audience = os.getenv("ML_JWT_AUDIENCE", "").strip() or None
    issuer = os.getenv("JWT_ISSUER", "sleepsense").strip() or "sleepsense"
    try:
        claims = jwt.decode(
            token,
            jwt_signing_key(secret),
            algorithms=["HS256"],
            issuer=issuer,
            audience=audience,
            options={"require": ["exp", "sub", "iss"]},
            leeway=env_int("ML_JWT_LEEWAY_SECONDS", 30, 0, 300),
        )
    except Exception as error:  # PyJWT exposes many exception types
        raise SecurityError("Invalid or expired bearer token", 401) from error
    if not isinstance(claims, dict) or not claims.get("sub"):
        raise SecurityError("Bearer token has no subject", 401)
    return claims


def authenticate(request: Request) -> AuthContext:
    """Authenticate one request according to ``ML_AUTH_MODE``."""

    mode = auth_mode()
    if mode == "none":
        return AuthContext("none", None, False)

    internal_header = request.headers.get("x-internal-token", "")
    if mode in {"token", "any"} and internal_header:
        expected = _internal_token()
        if not expected:
            raise SecurityError("ML_INTERNAL_TOKEN is not configured", 503)
        if hmac.compare_digest(internal_header, expected):
            return AuthContext("token", "service", True)

    bearer = request.headers.get("authorization", "")
    if mode in {"jwt", "any"} and bearer.lower().startswith("bearer "):
        claims = _decode_jwt(bearer[7:].strip())
        return AuthContext("jwt", str(claims["sub"]), False)

    if mode == "token":
        raise SecurityError("A valid X-Internal-Token header is required", 401)
    raise SecurityError("A valid bearer token is required", 401)


def security_status() -> dict[str, object]:
    """Non-secret authentication and policy metadata for ``/health``."""

    mode = auth_mode()
    return {
        "auth_mode": mode,
        "auth_required": mode != "none",
        "path_input_enabled": allow_path_input(),
        "legacy_pickle_enabled": trusted_mode() and allow_legacy_pickle(),
        "trusted_mode": trusted_mode(),
        "fallback_allowed": allow_fallback(),
        "allowed_backends": sorted(allowed_backends()),
    }


def upload_root() -> Path:
    configured = os.getenv("ML_UPLOAD_ROOT", "").strip()
    if configured:
        return Path(configured).resolve()
    return (Path(__file__).resolve().parents[1] / "uploads").resolve()


def resolve_recording_path(
    file_path: str,
    limits: LoadLimits | None = None,
    allowed_extensions: tuple[str, ...] = (".sseeg", ".npy", ".edf", ".pt"),
) -> Path:
    """Resolve a legacy path to a regular file inside ``ML_UPLOAD_ROOT``."""

    active = limits or load_limits()
    root = upload_root()
    candidate = Path(file_path)
    if not candidate.is_absolute():
        candidate = root / candidate
    if candidate.is_symlink():
        raise SecurityError("Symbolic links are not accepted", 403)
    try:
        resolved = candidate.resolve(strict=True)
    except FileNotFoundError as error:
        raise SecurityError("EEG file not found", 404) from error
    except OSError as error:
        raise SecurityError("Invalid EEG file path", 400) from error

    try:
        resolved.relative_to(root)
    except ValueError as error:
        raise SecurityError("EEG file is outside the configured upload root", 403) from error

    if not resolved.is_file():
        raise SecurityError("EEG path is not a regular file", 400)
    if resolved.suffix.lower() not in allowed_extensions:
        raise SecurityError(
            "Unsupported recording type. Use .sseeg, .npy, or .edf", 415
        )
    if resolved.stat().st_size > active.max_bytes:
        raise SecurityError(
            f"EEG file exceeds ML_MAX_UPLOAD_MB ({active.max_megabytes} MB)", 413
        )
    return resolved


@dataclass
class _Bucket:
    tokens: float
    updated: float


class RateLimiter:
    """Small in-memory token bucket keyed by client address or token hash."""

    def __init__(self, per_minute: int, capacity: int | None = None) -> None:
        self.per_minute = max(int(per_minute), 0)
        self.rate = self.per_minute / 60.0
        self.capacity = max(int(capacity or self.per_minute), 1)
        self._buckets: dict[str, _Bucket] = {}
        self._lock = threading.Lock()
        self._max_clients = 10_000

    def allow(self, key: str) -> bool:
        if self.per_minute <= 0:
            return True
        now = time.monotonic()
        with self._lock:
            if len(self._buckets) >= self._max_clients:
                self._buckets.clear()
            bucket = self._buckets.get(key)
            if bucket is None:
                bucket = _Bucket(float(self.capacity), now)
                self._buckets[key] = bucket
            elapsed = max(now - bucket.updated, 0.0)
            bucket.tokens = min(self.capacity, bucket.tokens + elapsed * self.rate)
            bucket.updated = now
            if bucket.tokens < 1.0:
                return False
            bucket.tokens -= 1.0
            return True


def _client_key(request: Request) -> str:
    if env_bool("ML_TRUST_PROXY", False):
        forwarded = request.headers.get("x-forwarded-for", "")
        if forwarded:
            return forwarded.split(",", 1)[0].strip()
    client = request.client
    return client.host if client is not None else "unknown"


class RateLimitMiddleware(BaseHTTPMiddleware):
    """Rate limit compute endpoints before they reach the predictor."""

    def __init__(self, app, per_minute: int | None = None) -> None:
        super().__init__(app)
        self._configured = per_minute
        self._limit = RateLimiter(per_minute) if per_minute is not None else None

    def _limiter(self) -> RateLimiter:
        per_minute = self._configured
        if per_minute is None:
            per_minute = env_int("ML_RATE_LIMIT_PER_MINUTE", 30, 0, 100_000)
        if self._limit is None or self._limit.per_minute != per_minute:
            self._limit = RateLimiter(per_minute)
        return self._limit

    async def dispatch(self, request: Request, call_next):
        if request.url.path in PROTECTED_PATHS:
            limiter = self._limiter()
            key = _client_key(request)
            if not limiter.allow(key):
                return JSONResponse(
                    status_code=429,
                    content={"detail": "Too many requests. Please try again later."},
                    headers={"Retry-After": "60"},
                )
        return await call_next(request)


class InferenceGuard:
    """Bound concurrent CPU work and enforce a wall-clock timeout."""

    def __init__(
        self,
        timeout_seconds: float | None = None,
        max_concurrent: int | None = None,
    ) -> None:
        self.timeout_seconds = float(
            timeout_seconds
            if timeout_seconds is not None
            else env_int("ML_INFERENCE_TIMEOUT_SECONDS", 120, 1, 3_600)
        )
        self.max_concurrent = int(
            max_concurrent
            if max_concurrent is not None
            else env_int("ML_MAX_CONCURRENT_REQUESTS", 1, 1, 64)
        )
        self._semaphore = threading.BoundedSemaphore(self.max_concurrent)

    async def run(self, function, *args):
        loop = asyncio.get_running_loop()

        def guarded():
            if not self._semaphore.acquire(timeout=self.timeout_seconds):
                raise InferenceBusy("The inference worker is busy")
            try:
                return function(*args)
            finally:
                self._semaphore.release()

        try:
            return await asyncio.wait_for(
                loop.run_in_executor(None, guarded), timeout=self.timeout_seconds + 1.0
            )
        except asyncio.TimeoutError as error:
            raise InferenceTimeout("Inference exceeded the configured timeout") from error


def token_fingerprint(request: Request) -> str | None:
    """A non-reversible identifier for logs; never log the raw credential."""

    credential = request.headers.get("authorization") or request.headers.get("x-internal-token")
    if not credential:
        return None
    return hashlib.sha256(credential.encode("utf-8")).hexdigest()[:16]
