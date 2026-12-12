"""Export a trained checkpoint to ONNX and check CPU parity."""

from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np

from .config import load_config
from .preprocessing import model_epoch_samples
from .train import export_onnx


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkpoint", type=Path)
    parser.add_argument("--output", type=Path, default=None)
    parser.add_argument("--config", type=Path, default=None)
    args = parser.parse_args(argv)

    import torch

    from .models import TemporalSleepNet

    config = load_config(args.config)
    metadata = json.loads(args.checkpoint.with_suffix(".json").read_text(encoding="utf-8"))
    model = TemporalSleepNet(config.model)
    model.load_state_dict(torch.load(args.checkpoint, map_location="cpu", weights_only=True))
    model.eval()

    output = args.output or args.checkpoint.with_suffix(".onnx")
    samples = model_epoch_samples(config.preprocess)
    export_onnx(model, output, config.model.context_epochs, samples)

    dummy = torch.zeros(1, config.model.context_epochs, samples)
    expected = model(dummy).detach().numpy()
    print(json.dumps({"onnx": str(output), "logits": np.asarray(expected).round(5).tolist()}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
