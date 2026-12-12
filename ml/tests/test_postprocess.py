"""Viterbi smoothing and temperature scaling."""

from __future__ import annotations

import numpy as np
import pytest

from sleepsense.calibration import fit_temperature, negative_log_likelihood, softmax
from sleepsense.labels import NUM_CLASSES
from sleepsense.postprocess import (
    combine_transition_matrices,
    smooth,
    to_log,
    transition_matrix,
    viterbi,
)


def test_transition_matrix_rows_are_distributions():
    labels = np.array([0, 0, 1, 1, 2, 2, 4, 2, 2, 3], dtype=np.int64)
    matrix = transition_matrix(labels, smoothing=0.0)
    assert matrix.shape == (NUM_CLASSES, NUM_CLASSES)
    for index in range(NUM_CLASSES):
        if matrix[index].sum() == 0:
            continue
        assert matrix[index].sum() == pytest.approx(1.0)
    assert matrix[0, 0] == pytest.approx(0.5)
    assert matrix[0, 1] == pytest.approx(0.5)


def test_combine_transition_matrices_is_normalised():
    labels = np.array([0, 1, 2, 3, 4], dtype=np.int64)
    combined = combine_transition_matrices(
        [transition_matrix(labels), transition_matrix(np.array([4, 3, 2, 1, 0]))]
    )
    assert np.allclose(combined.sum(axis=1), 1.0)


def test_combine_without_input_is_uniform():
    uniform = combine_transition_matrices([])
    assert np.allclose(uniform, np.full((NUM_CLASSES, NUM_CLASSES), 1 / NUM_CLASSES))


def test_viterbi_removes_single_epoch_flip():
    emissions = np.log(
        np.asarray(
            [
                [0.90, 0.02, 0.02, 0.02, 0.04],
                [0.02, 0.90, 0.02, 0.02, 0.04],
                [0.90, 0.02, 0.02, 0.02, 0.04],
            ]
        )
    )
    sticky = to_log(np.asarray([[0.97, 0.01, 0.005, 0.005, 0.01]] * NUM_CLASSES))
    path = viterbi(emissions, sticky)
    assert path.tolist() == [0, 0, 0]
    assert np.argmax(emissions, axis=1).tolist() == [0, 1, 0]


def test_viterbi_requires_two_dimensions():
    with pytest.raises(ValueError):
        viterbi(np.zeros(5), np.eye(NUM_CLASSES))


def test_viterbi_validation_shape_mismatch():
    with pytest.raises(ValueError):
        viterbi(np.zeros((3, NUM_CLASSES)), np.eye(3))


def test_viterbi_accepts_empty_sequence():
    assert viterbi(np.zeros((0, NUM_CLASSES)), np.eye(NUM_CLASSES)).tolist() == []


def test_softmax_is_a_distribution_and_argmax_preserving():
    logits = np.asarray([[3.0, 1.0, 0.0, -1.0, 2.0]])
    probabilities = softmax(logits, 2.5)
    assert probabilities.sum() == pytest.approx(1.0)
    assert int(probabilities.argmax()) == int(logits.argmax())


def test_fit_temperature_shrinks_overconfidence():
    rng = np.random.default_rng(0)
    labels = rng.integers(0, NUM_CLASSES, 400)
    logits = np.zeros((400, NUM_CLASSES))
    # Confident but mostly wrong: calibration must flatten the distribution.
    logits[np.arange(400), rng.integers(0, NUM_CLASSES, 400)] = 6.0
    temperature = fit_temperature(logits, labels)
    assert temperature > 1.0
    assert negative_log_likelihood(
        logits, labels, temperature
    ) < negative_log_likelihood(logits, labels, 1.0)


def test_smooth_without_transitions_returns_argmax():
    logits = np.asarray([[0.1, 2.0, 0.3, 0.0, 0.0], [3.0, 0.2, 0.1, 0.0, 0.0]])
    predictions, probabilities = smooth(logits, None, 1.0)
    assert predictions.tolist() == [1, 0]
    assert probabilities.shape == (2, NUM_CLASSES)


def test_smooth_with_uniform_transition_matches_argmax():
    rng = np.random.default_rng(3)
    logits = rng.normal(size=(20, NUM_CLASSES))
    uniform = to_log(np.full((NUM_CLASSES, NUM_CLASSES), 1.0 / NUM_CLASSES))
    predictions, _ = smooth(logits, uniform, 1.0)
    assert np.array_equal(predictions, logits.argmax(axis=1))


def test_smooth_handles_empty_sequence():
    predictions, probabilities = smooth(np.zeros((0, NUM_CLASSES)), to_log(np.eye(NUM_CLASSES)))
    assert predictions.tolist() == []
    assert probabilities.shape == (0, NUM_CLASSES)
