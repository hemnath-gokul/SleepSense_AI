"""Classification and AASM metrics without a scikit-learn dependency."""

from __future__ import annotations

import numpy as np

from .labels import NUM_CLASSES, STAGE_NAMES

MODEL_EPOCHS_PER_AASM_EPOCH = 1  # model epochs already span 30 seconds


def confusion_matrix(y_true: np.ndarray, y_pred: np.ndarray, num_classes: int = NUM_CLASSES) -> np.ndarray:
    matrix = np.zeros((num_classes, num_classes), dtype=np.int64)
    for truth, prediction in zip(np.asarray(y_true, dtype=int), np.asarray(y_pred, dtype=int)):
        if 0 <= truth < num_classes and 0 <= prediction < num_classes:
            matrix[truth, prediction] += 1
    return matrix


def _safe_divide(numerator: np.ndarray, denominator: np.ndarray) -> np.ndarray:
    output = np.zeros_like(numerator, dtype=np.float64)
    np.divide(numerator, denominator, out=output, where=denominator > 0)
    return output


def metrics_from_confusion(matrix: np.ndarray) -> dict[str, object]:
    support = matrix.sum(axis=1)
    predicted = matrix.sum(axis=0)
    true_positive = np.diag(matrix).astype(np.float64)
    precision = _safe_divide(true_positive, predicted)
    recall = _safe_divide(true_positive, support)
    f1 = _safe_divide(2 * precision * recall, precision + recall)

    present = support > 0
    per_class = {
        STAGE_NAMES[index]: {
            "precision": round(float(precision[index]), 4),
            "recall": round(float(recall[index]), 4),
            "f1": round(float(f1[index]), 4),
            "support": int(support[index]),
        }
        for index in range(matrix.shape[0])
    }
    total = int(matrix.sum())
    return {
        "accuracy": round(float(true_positive.sum() / total), 4) if total else 0.0,
        "balanced_accuracy": round(float(recall[present].mean()), 4) if present.any() else 0.0,
        "macro_f1": round(float(f1[present].mean()), 4) if present.any() else 0.0,
        "weighted_f1": round(float((f1[present] * support[present]).sum() / support[present].sum()), 4)
        if support[present].sum()
        else 0.0,
        "cohen_kappa": round(kappa_from_matrix(matrix), 4),
        "support": total,
        "per_class": per_class,
        "confusion_matrix": matrix.tolist(),
    }


def kappa_from_matrix(matrix: np.ndarray) -> float:
    total = matrix.sum()
    if total == 0:
        return 0.0
    observed = np.trace(matrix) / total
    expected = (matrix.sum(axis=0) * matrix.sum(axis=1)).sum() / (total * total)
    if expected >= 1.0:
        return 0.0
    return float((observed - expected) / (1.0 - expected))


def aasm_majority(epochs: np.ndarray, group: int = MODEL_EPOCHS_PER_AASM_EPOCH) -> np.ndarray:
    """Majority-vote runs of ``group`` model epochs into one stage each.

    Ties keep the previous AASM stage (or the first epoch's stage), mirroring
    the clinical convention of continuing the preceding stage rather than
    inventing a new one.
    """

    values = np.asarray(epochs, dtype=np.int64).reshape(-1)
    grouped: list[int] = []
    previous = int(values[0]) if values.size else 0
    for start in range(0, values.size, group):
        chunk = values[start : start + group]
        counts = np.bincount(chunk, minlength=NUM_CLASSES)
        maximum = counts.max()
        winners = np.flatnonzero(counts == maximum)
        if len(winners) == 1:
            choice = int(winners[0])
        elif start > 0:
            choice = previous
        else:
            choice = int(chunk[0])
        grouped.append(choice)
        previous = choice
    return np.asarray(grouped, dtype=np.int64)


def evaluate_recording(labels: np.ndarray, predictions: np.ndarray) -> dict[str, object]:
    labels = np.asarray(labels, dtype=np.int64).reshape(-1)
    predictions = np.asarray(predictions, dtype=np.int64).reshape(-1)
    result = {
        "epoch_metrics": metrics_from_confusion(confusion_matrix(labels, predictions)),
        "aasm_metrics": metrics_from_confusion(
            confusion_matrix(aasm_majority(labels), aasm_majority(predictions))
        ),
    }
    return result


def aggregate_confusions(confusions: list[np.ndarray]) -> dict[str, object]:
    if not confusions:
        return metrics_from_confusion(np.zeros((NUM_CLASSES, NUM_CLASSES), dtype=np.int64))
    return metrics_from_confusion(np.stack(confusions, axis=0).sum(axis=0))


def markdown_row(name: str, metrics: dict[str, object]) -> str:
    return (
        f"| {name} | {metrics['support']} | {metrics['accuracy']:.4f} | "
        f"{metrics['balanced_accuracy']:.4f} | {metrics['macro_f1']:.4f} | "
        f"{metrics['cohen_kappa']:.4f} |"
    )
