"""Post-hoc temperature scaling.

Temperature is fitted on a held-out recording and stored in the checkpoint
metadata. Argmax predictions are invariant to the temperature; the calibrated
probabilities are what improve confidence estimates and downstream reports.
"""

from __future__ import annotations

import numpy as np
from scipy.optimize import minimize_scalar


def softmax(logits: np.ndarray, temperature: float = 1.0) -> np.ndarray:
    values = np.asarray(logits, dtype=np.float64) / max(float(temperature), 1e-3)
    values = values - values.max(axis=-1, keepdims=True)
    exp = np.exp(values)
    return (exp / exp.sum(axis=-1, keepdims=True)).astype(np.float64)


def negative_log_likelihood(logits: np.ndarray, labels: np.ndarray, temperature: float) -> float:
    probabilities = softmax(logits, temperature)
    picked = probabilities[np.arange(len(labels)), np.asarray(labels, dtype=int)]
    return float(-np.log(np.clip(picked, 1e-12, 1.0)).mean())


def fit_temperature(logits: np.ndarray, labels: np.ndarray) -> float:
    """Fit a single scalar temperature by minimising validation NLL."""

    values = np.asarray(logits, dtype=np.float64)
    targets = np.asarray(labels, dtype=np.int64)
    if values.size == 0 or targets.size == 0 or values.shape[0] != targets.size:
        return 1.0

    result = minimize_scalar(
        lambda temperature: negative_log_likelihood(values, targets, float(temperature)),
        bounds=(0.05, 20.0),
        method="bounded",
        options={"xatol": 1e-4},
    )
    if not result.success or not np.isfinite(result.fun):
        return 1.0
    return round(float(result.x), 4)
