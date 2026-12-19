"""Viterbi smoothing over predicted sleep stages.

Sleep stages are strongly autocorrelated, so a transition prior learned from
training recordings removes implausible single-epoch flips without access to
future labels.
"""

from __future__ import annotations

import numpy as np

from .labels import NUM_CLASSES


def transition_matrix(labels: np.ndarray, num_classes: int = NUM_CLASSES, smoothing: float = 1.0) -> np.ndarray:
    """Row-normalised stage transition probabilities from one recording.

    Stages that never occur as a source get a uniform row so downstream Viterbi
    decoding always has finite transition costs.
    """

    counts = np.full((num_classes, num_classes), float(smoothing), dtype=np.float64)
    values = np.asarray(labels, dtype=np.int64).reshape(-1)
    for previous, current in zip(values[:-1], values[1:]):
        counts[int(previous), int(current)] += 1.0
    totals = counts.sum(axis=1, keepdims=True)
    matrix = np.full((num_classes, num_classes), 1.0 / num_classes, dtype=np.float64)
    np.divide(counts, totals, out=matrix, where=totals > 0)
    return matrix


def combine_transition_matrices(matrices: list[np.ndarray], num_classes: int = NUM_CLASSES) -> np.ndarray:
    if not matrices:
        return np.full((num_classes, num_classes), 1.0 / num_classes)
    stacked = np.stack(matrices, axis=0).sum(axis=0)
    return stacked / stacked.sum(axis=1, keepdims=True)


def to_log(matrix: np.ndarray, epsilon: float = 1e-12) -> np.ndarray:
    return np.log(np.clip(np.asarray(matrix, dtype=np.float64), epsilon, 1.0))


def viterbi(log_probabilities: np.ndarray, transition_log: np.ndarray) -> np.ndarray:
    """Return the most likely stage path for a sequence of emission log-probs."""

    emissions = np.asarray(log_probabilities, dtype=np.float64)
    if emissions.ndim != 2:
        raise ValueError("emissions must be (timesteps, classes)")
    steps, classes = emissions.shape
    if steps == 0:
        return np.zeros(0, dtype=np.int64)
    if transition_log.shape != (classes, classes):
        raise ValueError("transition matrix shape does not match emissions")

    scores = emissions[0].copy()
    backpointers = np.zeros((steps, classes), dtype=np.int64)
    for step in range(1, steps):
        candidates = scores[:, None] + transition_log
        backpointers[step] = np.argmax(candidates, axis=0)
        scores = candidates[backpointers[step], np.arange(classes)] + emissions[step]

    path = np.zeros(steps, dtype=np.int64)
    path[-1] = int(np.argmax(scores))
    for step in range(steps - 1, 0, -1):
        path[step - 1] = backpointers[step, path[step]]
    return path


def smooth(
    logits: np.ndarray,
    transition_log: np.ndarray | None,
    temperature: float = 1.0,
) -> tuple[np.ndarray, np.ndarray]:
    """Temperature-scale, then Viterbi-decode.

    Returns ``(predictions, calibrated_probabilities)``. Predictions are
    unchanged when no transition matrix is supplied.
    """

    from .calibration import softmax

    values = np.asarray(logits, dtype=np.float64)
    probabilities = softmax(values, temperature)
    if transition_log is None or values.shape[0] == 0:
        return np.argmax(probabilities, axis=-1).astype(np.int64), probabilities
    emissions = np.log(np.clip(probabilities, 1e-12, 1.0))
    return viterbi(emissions, transition_log), probabilities
