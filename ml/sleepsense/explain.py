"""Grad-CAM-style explanations for the temporal model.

The target is the centre-epoch logit. Gradients with respect to the epoch
encoder output give one importance value per contextual epoch, which the API
can return alongside the prediction. Occlusion saliency in
:mod:`sleepsense.runtime` is used when the active backend is ONNX or heuristic.
"""

from __future__ import annotations

import numpy as np


def gradcam_epoch_importance(model, windows: np.ndarray, target_class: int) -> np.ndarray:
    """Return ``context_epochs`` non-negative importances for one window.

    ``windows`` is a single ``(context_epochs, samples)`` array. The values are
    normalised to sum to 1.0 for stable display.
    """

    import torch

    tensor = torch.as_tensor(np.asarray(windows, dtype=np.float32)[None, ...], dtype=torch.float32)
    model.eval()

    embeddings: list[torch.Tensor] = []

    def hook(_module, _inputs, output):
        output.retain_grad()
        embeddings.append(output)

    handle = model.encoder.register_forward_hook(hook)
    try:
        tensor.requires_grad_(True)
        logits = model(tensor)
        model.zero_grad(set_to_none=True)
        logits[0, int(target_class)].backward()
        if not embeddings:
            raise RuntimeError("encoder hook did not fire")
        embedding = embeddings[-1]  # encoder output: (context, embed_dim) or (1, context, embed_dim)
        gradients = embedding.grad
        if gradients is None:
            raise RuntimeError("no gradient reached the epoch encoder")
        if gradients.ndim == 3:
            gradients = gradients[0]
        importance = gradients.abs().mean(dim=-1).detach().cpu().numpy().astype(np.float64)
    finally:
        handle.remove()
        model.zero_grad(set_to_none=True)

    total = importance.sum()
    if total <= 0:
        return np.full(importance.shape, 1.0 / max(len(importance), 1), dtype=np.float64)
    return importance / total


def top_epochs(importance: np.ndarray, count: int = 3) -> list[int]:
    order = np.argsort(-np.asarray(importance, dtype=np.float64))
    return [int(index) for index in order[:count]]
