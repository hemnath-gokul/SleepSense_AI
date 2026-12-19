"""Training and leave-one-recording-out evaluation.

Usage examples::

    # Honest LORO evaluation on the local recordings (inner recording held out
    # from each fold for early stopping and temperature fitting)
    ml/myenv/Scripts/python.exe -m sleepsense.train --loro --epochs 24 --train-stride 2

    # Resume after an interruption; finished folds are loaded from the report
    ml/myenv/Scripts/python.exe -m sleepsense.train --loro --resume \
        --epochs 24 --train-stride 2

    # Deployment checkpoint trained on all but one held-out recording
    ml/myenv/Scripts/python.exe -m sleepsense.train --version temporal-v1

The split is recording-wise, never epoch-wise: epochs from one night cannot
appear in both training and validation.
"""

from __future__ import annotations

import argparse
import copy
import json
import logging
import sys
from dataclasses import asdict, dataclass, replace
from datetime import datetime, timezone
from pathlib import Path
from typing import Iterable

import numpy as np

from .calibration import fit_temperature, negative_log_likelihood
from .config import AppConfig, TrainConfig, config_dict, load_config
from .data import Recording, discover_recordings, window_matrix
from .labels import NUM_CLASSES, STAGE_NAMES
from .metrics import (
    confusion_matrix,
    evaluate_recording,
    markdown_row,
    metrics_from_confusion,
)
from .postprocess import combine_transition_matrices, smooth, to_log, transition_matrix
from .preprocessing import as_epoch_matrix, model_epoch_samples, prepare_epochs

logger = logging.getLogger("sleepsense.train")

ML_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_DATA = ML_ROOT.parent / "backend" / "uploads"


@dataclass
class PreparedRecording:
    name: str
    epochs: np.ndarray
    labels: np.ndarray
    digest: str

    def __len__(self) -> int:
        return int(self.labels.shape[0])


def prepare_recordings(recordings: Iterable[Recording], config: AppConfig) -> list[PreparedRecording]:
    prepared: list[PreparedRecording] = []
    for recording in recordings:
        if recording.labels is None:
            continue
        matrix = as_epoch_matrix(recording.samples)
        prepared.append(
            PreparedRecording(
                name=recording.name,
                epochs=prepare_epochs(matrix, config.preprocess),
                labels=recording.labels.astype(np.int64),
                digest=recording.digest or "",
            )
        )
    return prepared


def split_indices(count: int, test_index: int | None) -> tuple[list[int], int | None, int | None]:
    """Return ``(train, validation, test)`` recording indices.

    With ``test_index`` set, the next recording is used for early stopping and
    calibration, so the test recording never influences the model.
    """

    if test_index is None:
        validation = count - 1
        return [index for index in range(count) if index != validation], validation, None
    if count < 3:
        raise ValueError("leave-one-recording-out needs at least three recordings")
    validation = (test_index + 1) % count
    train = [index for index in range(count) if index not in (test_index, validation)]
    return train, validation, test_index


def _gather(recordings: list[PreparedRecording], items: list[tuple[int, int]], context: int) -> np.ndarray:
    output = np.empty((len(items), context, recordings[0].epochs.shape[1]), dtype=np.float32)
    by_recording: dict[int, list[int]] = {}
    for position, (recording_index, center) in enumerate(items):
        by_recording.setdefault(recording_index, []).append(position)
    for recording_index, positions in by_recording.items():
        centers = np.asarray([items[position][1] for position in positions], dtype=np.int64)
        output[positions] = window_matrix(recordings[recording_index].epochs, centers, context)
    return output


def _items(
    recordings: list[PreparedRecording], indices: list[int], stride: int = 1
) -> list[tuple[int, int]]:
    step = max(int(stride), 1)
    return [
        (recording_index, center)
        for recording_index in indices
        for center in range(0, len(recordings[recording_index]), step)
    ]


def augment(batch: np.ndarray, rng: np.random.Generator, config: TrainConfig) -> np.ndarray:
    """Time shift, amplitude scaling, and low-level noise."""

    augmented = batch
    if config.time_shift_samples > 0:
        shift = int(rng.integers(-config.time_shift_samples, config.time_shift_samples + 1))
        if shift:
            augmented = np.roll(augmented, shift, axis=-1)
    if config.amplitude_scale > 0:
        scale_shape = (len(batch),) + (1,) * (np.ndim(batch) - 1)
        scale = rng.uniform(
            1.0 - config.amplitude_scale, 1.0 + config.amplitude_scale, size=scale_shape
        )
        augmented = augmented * scale.astype(np.float32)
    if config.noise_std > 0:
        augmented = augmented + rng.normal(0.0, config.noise_std, size=augmented.shape).astype(np.float32)
    return np.ascontiguousarray(augmented, dtype=np.float32)


def predict_logits(
    model,
    recordings: list[PreparedRecording],
    indices: list[int],
    context: int,
    batch_size: int = 256,
) -> tuple[np.ndarray, np.ndarray]:
    """Run the model over every epoch of the selected recordings."""

    import torch

    logits: list[np.ndarray] = []
    labels: list[np.ndarray] = []
    model.eval()
    with torch.no_grad():
        for recording_index in indices:
            recording = recordings[recording_index]
            centers = np.arange(len(recording))
            outputs: list[np.ndarray] = []
            for start in range(0, len(centers), batch_size):
                windows = window_matrix(
                    recording.epochs, centers[start : start + batch_size], context
                )
                tensor = torch.from_numpy(np.ascontiguousarray(windows, dtype=np.float32))
                outputs.append(model(tensor).numpy())
            logits.append(np.concatenate(outputs, axis=0))
            labels.append(recording.labels)
    if not logits:
        return np.zeros((0, NUM_CLASSES), dtype=np.float32), np.zeros(0, dtype=np.int64)
    return np.concatenate(logits, axis=0), np.concatenate(labels, axis=0)


def _class_weights(labels: np.ndarray) -> np.ndarray:
    counts = np.bincount(np.asarray(labels, dtype=np.int64), minlength=NUM_CLASSES).astype(np.float64)
    total = counts.sum()
    weights = np.zeros(NUM_CLASSES, dtype=np.float64)
    present = counts > 0
    weights[present] = total / (present.sum() * counts[present])
    if present.any():
        weights[present] = weights[present] / weights[present].mean()
    return weights.astype(np.float32)


def _transition_from(prepared: list[PreparedRecording], indices: list[int]) -> np.ndarray:
    matrices = [transition_matrix(prepared[index].labels) for index in indices]
    return combine_transition_matrices(matrices)


def train_model(
    prepared: list[PreparedRecording],
    train_indices: list[int],
    validation_index: int,
    config: AppConfig,
    *,
    max_epochs: int | None = None,
    max_batches: int | None = None,
    seed: int | None = None,
) -> tuple[object, dict[str, object]]:
    import torch
    import torch.nn as nn

    from .models import build_model

    train_config = config.train
    seed = train_config.seed if seed is None else seed
    torch.manual_seed(seed)
    np.random.seed(seed)
    rng = np.random.default_rng(seed)
    torch.set_num_threads(max(int(train_config.num_threads), 1))
    try:
        torch.use_deterministic_algorithms(True, warn_only=True)
    except (RuntimeError, AttributeError):  # pragma: no cover - older torch
        pass

    train_recordings = [prepared[index] for index in train_indices]
    validation = prepared[validation_index]
    all_labels = np.concatenate([recording.labels for recording in train_recordings])
    weights = None
    if train_config.class_weighting:
        weights = torch.from_numpy(_class_weights(all_labels))
    criterion = nn.CrossEntropyLoss(weight=weights, label_smoothing=train_config.label_smoothing)

    model = build_model(config.model)
    optimizer = torch.optim.AdamW(
        model.parameters(),
        lr=train_config.learning_rate,
        weight_decay=train_config.weight_decay,
    )
    scheduler = torch.optim.lr_scheduler.ReduceLROnPlateau(
        optimizer, mode="max", factor=0.5, patience=2, min_lr=1e-6
    )

    items = _items(
        train_recordings, list(range(len(train_recordings))), train_config.train_stride
    )
    context = config.model.context_epochs
    epochs = train_config.max_epochs if max_epochs is None else max_epochs
    best_state: dict[str, object] | None = None
    best_f1 = -1.0
    best_epoch = 0
    stale = 0
    history: list[dict[str, float | int]] = []

    for epoch in range(1, epochs + 1):
        model.train()
        rng.shuffle(items)
        batches = list(range(0, len(items), train_config.batch_size))
        if max_batches is not None:
            batches = batches[:max_batches]
        running_loss = 0.0
        seen = 0

        for batch_index in batches:
            batch_items = items[batch_index : batch_index + train_config.batch_size]
            windows = _gather(train_recordings, batch_items, context)
            windows = augment(windows, rng, train_config)
            targets = np.asarray(
                [train_recordings[index].labels[center] for index, center in batch_items],
                dtype=np.int64,
            )
            inputs = torch.from_numpy(windows)
            labels = torch.from_numpy(targets)
            optimizer.zero_grad(set_to_none=True)
            logits = model(inputs)
            loss = criterion(logits, labels)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), train_config.grad_clip)
            optimizer.step()
            running_loss += float(loss.detach()) * len(labels)
            seen += len(labels)

        validation_logits, validation_labels = predict_logits(
            model, prepared, [validation_index], context
        )
        raw_predictions = validation_logits.argmax(axis=1)
        metrics = metrics_from_confusion(confusion_matrix(validation_labels, raw_predictions))
        scheduler.step(metrics["macro_f1"])
        history.append(
            {
                "epoch": epoch,
                "loss": round(running_loss / max(seen, 1), 6),
                "val_macro_f1": metrics["macro_f1"],
                "val_kappa": metrics["cohen_kappa"],
                "learning_rate": optimizer.param_groups[0]["lr"],
            }
        )
        logger.info(
            "epoch %d/%d loss %.4f val_macro_f1 %.4f val_kappa %.4f lr %.2e",
            epoch,
            epochs,
            history[-1]["loss"],
            metrics["macro_f1"],
            metrics["cohen_kappa"],
            history[-1]["learning_rate"],
        )

        if metrics["macro_f1"] > best_f1 + 1e-4:
            best_f1 = float(metrics["macro_f1"])
            best_epoch = epoch
            stale = 0
            best_state = copy.deepcopy(model.state_dict())
        else:
            stale += 1
            if stale >= train_config.patience:
                logger.info("early stopping at epoch %d (best %d)", epoch, best_epoch)
                break

    if best_state is not None:
        model.load_state_dict(best_state)

    validation_logits, validation_labels = predict_logits(
        model, prepared, [validation_index], context
    )
    temperature = fit_temperature(validation_logits, validation_labels)
    transition = _transition_from(prepared, train_indices)
    smoothed_predictions, _ = smooth(validation_logits, to_log(transition), temperature)
    raw_metrics = metrics_from_confusion(confusion_matrix(validation_labels, validation_logits.argmax(axis=1)))
    smoothed_metrics = metrics_from_confusion(confusion_matrix(validation_labels, smoothed_predictions))
    nll_before = negative_log_likelihood(validation_logits, validation_labels, 1.0)
    nll_after = negative_log_likelihood(validation_logits, validation_labels, temperature)

    summary = {
        "validation_recording": validation.name,
        "best_epoch": best_epoch,
        "epochs_run": len(history),
        "temperature": temperature,
        "nll_before": round(nll_before, 6),
        "nll_after": round(nll_after, 6),
        "raw_metrics": raw_metrics,
        "smoothed_metrics": smoothed_metrics,
        "history": history,
        "parameter_count": int(model.count_parameters()),
        "train_recordings": [recording.name for recording in train_recordings],
        "validation_epochs": int(len(validation_labels)),
    }
    metadata = {
        "temperature": temperature,
        "transitions": transition.tolist(),
        "metrics": {"raw": raw_metrics, "smoothed": smoothed_metrics},
        "training": summary,
    }
    return model, metadata


def export_onnx(model, path: Path, context: int, epoch_samples: int) -> None:
    import torch

    path.parent.mkdir(parents=True, exist_ok=True)
    dummy = torch.zeros(1, context, epoch_samples, dtype=torch.float32)
    torch.onnx.export(
        model,
        dummy,
        str(path),
        input_names=["epochs"],
        output_names=["logits"],
        dynamic_axes={"epochs": {0: "batch"}, "logits": {0: "batch"}},
        opset_version=17,
        dynamo=False,
    )
    try:
        import onnxruntime as ort

        session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
        expected = model(dummy).detach().numpy()
        actual = session.run(None, {"epochs": dummy.numpy()})[0]
        if not np.allclose(expected, actual, atol=1e-4):
            raise RuntimeError("ONNX output does not match the Torch model")
    except ImportError:  # pragma: no cover - optional at export time
        logger.warning("onnxruntime not installed; skipping ONNX parity check")


def save_checkpoint(
    model,
    metadata: dict[str, object],
    output_dir: Path,
    version: str,
    config: AppConfig,
    *,
    activate: bool,
    export: bool = True,
) -> tuple[Path, Path | None]:
    import torch

    output_dir.mkdir(parents=True, exist_ok=True)
    full_metadata: dict[str, object] = {
        "version": version,
        "created_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "model": asdict(config.model),
        "preprocess": asdict(config.preprocess),
        "train": asdict(config.train),
        "model_epoch_samples": model_epoch_samples(config.preprocess),
        "classes": [STAGE_NAMES[index] for index in sorted(STAGE_NAMES)],
        "smoothing": config.inference.smoothing,
        "seed": config.train.seed,
        "torch_version": getattr(torch, "__version__", "unknown"),
        **metadata,
    }
    checkpoint_path = output_dir / f"{version}.pt"
    torch.save(model.state_dict(), checkpoint_path)
    (output_dir / f"{version}.json").write_text(
        json.dumps(full_metadata, indent=2) + "\n", encoding="utf-8"
    )
    onnx_path: Path | None = None
    if export:
        onnx_path = output_dir / f"{version}.onnx"
        export_onnx(
            model,
            onnx_path,
            config.model.context_epochs,
            model_epoch_samples(config.preprocess),
        )
    if activate:
        (output_dir / "manifest.json").write_text(
            json.dumps({"active_version": version, "updated_at": full_metadata["created_at"]}, indent=2) + "\n",
            encoding="utf-8",
        )
    return checkpoint_path, onnx_path


def evaluate_fold(
    prepared: list[PreparedRecording],
    test_index: int,
    model,
    metadata: dict[str, object],
    config: AppConfig,
) -> dict[str, object]:
    context = config.model.context_epochs
    logits, labels = predict_logits(model, prepared, [test_index], context)
    temperature = float(metadata.get("temperature", 1.0))
    transitions = np.asarray(metadata.get("transitions"), dtype=np.float64)
    smoothed_predictions, _ = smooth(logits, to_log(transitions), temperature)
    report = evaluate_recording(labels, smoothed_predictions)
    report["raw"] = metrics_from_confusion(confusion_matrix(labels, logits.argmax(axis=1)))
    report["recording"] = prepared[test_index].name
    report["epochs"] = int(len(labels))
    report["temperature"] = temperature
    return report


def _loro_report(
    prepared: list[PreparedRecording],
    folds: list[dict[str, object]],
    config: AppConfig,
    *,
    complete: bool,
) -> dict[str, object]:
    """Build the report payload from the folds completed so far."""

    order = {recording.name: index for index, recording in enumerate(prepared)}
    folds = sorted(folds, key=lambda fold: order.get(str(fold.get("recording")), 0))
    report: dict[str, object] = {
        "generated_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "protocol": "leave-one-recording-out with an inner validation recording",
        "complete": complete,
        "recordings": [recording.name for recording in prepared],
        "epochs": int(sum(len(recording) for recording in prepared)),
        "class_distribution": {
            STAGE_NAMES[index]: int(
                sum(int(np.sum(recording.labels == index)) for recording in prepared)
            )
            for index in sorted(STAGE_NAMES)
        },
        "folds": folds,
        "config": config_dict(config),
    }
    if not folds:
        return report

    epoch_matrix = np.asarray([fold["epoch_metrics"]["confusion_matrix"] for fold in folds])
    aasm_matrix = np.asarray([fold["aasm_metrics"]["confusion_matrix"] for fold in folds])
    raw_matrix = np.asarray([fold["raw"]["confusion_matrix"] for fold in folds])
    aggregate: dict[str, object] = {
        "epoch_metrics": metrics_from_confusion(epoch_matrix.sum(axis=0)),
        "aasm_metrics": metrics_from_confusion(aasm_matrix.sum(axis=0)),
        "raw_epoch_metrics": metrics_from_confusion(raw_matrix.sum(axis=0)),
    }
    macro_values = [float(fold["epoch_metrics"]["macro_f1"]) for fold in folds]
    aggregate["mean_epoch_macro_f1"] = round(float(np.mean(macro_values)), 4)
    aggregate["std_epoch_macro_f1"] = round(float(np.std(macro_values)), 4)
    report["aggregate"] = aggregate
    return report


def _write_loro_report(
    output: Path,
    prepared: list[PreparedRecording],
    folds: list[dict[str, object]],
    config: AppConfig,
    *,
    complete: bool,
) -> dict[str, object]:
    report = _loro_report(prepared, folds, config, complete=complete)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if complete:
        markdown_path = output.with_suffix(".md")
        markdown_path.write_text(_loro_markdown(report) + "\n", encoding="utf-8")
        logger.info("wrote %s and %s", output, markdown_path)
    return report


def _loro_markdown(report: dict[str, object]) -> str:
    aggregate = report["aggregate"]
    lines = [
        "# Leave-one-recording-out evaluation",
        "",
        f"Generated: {report['generated_at']}",
        "",
        "| Held-out recording | Epochs | Accuracy | Balanced acc. | Macro F1 | Kappa |",
        "| --- | ---: | ---: | ---: | ---: | ---: |",
    ]
    for fold in report["folds"]:
        lines.append(markdown_row(fold["recording"], fold["epoch_metrics"]))
    lines += [
        "",
        "| Aggregate (all held-out epochs) | Epochs | Accuracy | Balanced acc. | Macro F1 | Kappa |",
        "| --- | ---: | ---: | ---: | ---: | ---: |",
        markdown_row("30-second epochs", aggregate["epoch_metrics"]),
        markdown_row("AASM grouping", aggregate["aasm_metrics"]),
        "",
        f"Mean per-recording macro F1: {aggregate['mean_epoch_macro_f1']:.4f} "
        f"± {aggregate['std_epoch_macro_f1']:.4f}.",
        "",
        "Every test recording is excluded from both training and early stopping/calibration.",
    ]
    return "\n".join(lines)


def run_loro(
    prepared: list[PreparedRecording],
    config: AppConfig,
    output: Path,
    *,
    max_epochs: int | None,
    max_batches: int | None,
    resume: bool = False,
) -> dict[str, object]:
    names = [recording.name for recording in prepared]
    folds: list[dict[str, object]] = []
    if resume and output.exists():
        try:
            previous = json.loads(output.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            logger.warning("ignoring unreadable resume file %s", output)
            previous = {}
        existing = previous.get("folds") or []
        recorded_names = previous.get("recordings")
        if (
            existing
            and recorded_names in (None, names)
            and all(fold.get("recording") in names for fold in existing)
        ):
            folds = list(existing)
            logger.info(
                "resuming with %d/%d folds from %s", len(folds), len(prepared), output
            )
        elif existing:
            logger.warning("ignoring %s: recordings do not match the current data", output)
    completed = {str(fold.get("recording")) for fold in folds}

    for test_index in range(len(prepared)):
        train_indices, validation_index, test = split_indices(len(prepared), test_index)
        test_name = prepared[test].name
        if test_name in completed:
            logger.info("skipping fold %d/%d %s (already evaluated)", test_index + 1, len(prepared), test_name)
            continue
        logger.info(
            "fold %d/%d test=%s validation=%s train=%s",
            test_index + 1,
            len(prepared),
            test_name,
            prepared[validation_index].name,
            [prepared[index].name for index in train_indices],
        )
        model, metadata = train_model(
            prepared,
            train_indices,
            validation_index,
            config,
            max_epochs=max_epochs,
            max_batches=max_batches,
        )
        result = evaluate_fold(prepared, test, model, metadata, config)
        result["validation_recording"] = prepared[validation_index].name
        result["train_recordings"] = [prepared[index].name for index in train_indices]
        result["best_epoch"] = metadata["training"]["best_epoch"]
        folds.append(result)
        # Persist partial results so a long CPU run survives interruption.
        _write_loro_report(output, prepared, folds, config, complete=False)
        logger.info(
            "fold %s: epoch_macro_f1 %.4f aasm_macro_f1 %.4f raw_epoch_macro_f1 %.4f",
            test_name,
            result["epoch_metrics"]["macro_f1"],
            result["aasm_metrics"]["macro_f1"],
            result["raw"]["macro_f1"],
        )

    report = _write_loro_report(output, prepared, folds, config, complete=True)
    return report


def _setup_logging(directory: Path) -> None:
    directory.mkdir(parents=True, exist_ok=True)
    handler = logging.FileHandler(directory / "train.log", encoding="utf-8")
    handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(message)s"))
    root = logging.getLogger("sleepsense")
    root.setLevel(logging.INFO)
    root.addHandler(handler)
    if not any(isinstance(existing, logging.StreamHandler) and not isinstance(existing, logging.FileHandler) for existing in root.handlers):
        stream = logging.StreamHandler(sys.stdout)
        stream.setFormatter(logging.Formatter("%(message)s"))
        root.addHandler(stream)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, default=None)
    parser.add_argument("--data", type=Path, default=DEFAULT_DATA)
    parser.add_argument("--fold", type=str, default=None, help="held-out recording filename")
    parser.add_argument("--loro", action="store_true", help="run leave-one-recording-out")
    parser.add_argument("--loro-output", type=Path, default=None)
    parser.add_argument(
        "--resume",
        action="store_true",
        help="reuse already-finished folds from an interrupted --loro report",
    )
    parser.add_argument("--val", type=str, default=None, help="validation recording for the final model")
    parser.add_argument("--epochs", type=int, default=None, help="override max epochs")
    parser.add_argument("--max-batches", type=int, default=None, help="debug: limit batches per epoch")
    parser.add_argument("--train-stride", type=int, default=None, help="use every Nth epoch for training")
    parser.add_argument("--threads", type=int, default=None, help="torch CPU threads (override train.num_threads)")
    parser.add_argument("--version", type=str, default=None)
    parser.add_argument("--output", type=Path, default=None)
    parser.add_argument("--artifacts", type=Path, default=None)
    parser.add_argument("--no-onnx", action="store_true")
    args = parser.parse_args(argv)

    config = load_config(args.config)
    if args.artifacts is not None:
        config = replace(config, artifacts_dir=args.artifacts.resolve())
    train_overrides: dict[str, int] = {}
    if args.epochs is not None:
        train_overrides["max_epochs"] = args.epochs
    if args.train_stride is not None:
        train_overrides["train_stride"] = args.train_stride
    if args.threads is not None:
        train_overrides["num_threads"] = args.threads
    if train_overrides:
        config = replace(config, train=replace(config.train, **train_overrides))

    version = args.version or config.version
    run_stamp = datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S")
    run_directory = args.output or (ML_ROOT / "runs" / run_stamp)
    _setup_logging(run_directory)

    logger.info("loading recordings from %s", args.data)
    recordings = discover_recordings(args.data, config.preprocess, require_labels=True)
    if len(recordings) < 3:
        raise SystemExit(f"need at least 3 recordings, found {len(recordings)}")
    prepared = prepare_recordings(recordings, config)
    logger.info(
        "prepared %d recordings / %d epochs", len(prepared), sum(len(recording) for recording in prepared)
    )
    (run_directory / "config.json").write_text(
        json.dumps(config_dict(config), indent=2) + "\n", encoding="utf-8"
    )

    if args.loro:
        output = args.loro_output or (ML_ROOT / "audit" / "loro-report.json")
        report = run_loro(
            prepared,
            config,
            output,
            max_epochs=args.epochs,
            max_batches=args.max_batches,
            resume=args.resume,
        )
        print(json.dumps(report["aggregate"], indent=2))
        return 0

    if args.fold:
        names = [recording.name for recording in prepared]
        if args.fold not in names:
            raise SystemExit(f"unknown recording {args.fold}; choose from {names}")
        test_index = names.index(args.fold)
        train_indices, validation_index, _ = split_indices(len(prepared), test_index)
        model, metadata = train_model(
            prepared,
            train_indices,
            validation_index,
            config,
            max_epochs=args.epochs,
            max_batches=args.max_batches,
        )
        result = evaluate_fold(prepared, test_index, model, metadata, config)
        result["validation_recording"] = prepared[validation_index].name
        print(json.dumps(result["epoch_metrics"], indent=2))
        (run_directory / "fold-report.json").write_text(
            json.dumps(result, indent=2) + "\n", encoding="utf-8"
        )
        save_checkpoint(
            model,
            metadata,
            run_directory,
            version,
            config,
            activate=False,
            export=not args.no_onnx,
        )
        return 0

    # Final deployment model: hold out one recording for early stopping and
    # calibration so no test data leaks into the checkpoint.
    names = [recording.name for recording in prepared]
    validation_name = args.val or names[-1]
    if validation_name not in names:
        raise SystemExit(f"unknown validation recording {validation_name}; choose from {names}")
    validation_index = names.index(validation_name)
    train_indices = [index for index in range(len(prepared)) if index != validation_index]
    logger.info("final training: validation=%s train=%s", validation_name, [names[index] for index in train_indices])
    model, metadata = train_model(
        prepared,
        train_indices,
        validation_index,
        config,
        max_epochs=args.epochs,
        max_batches=args.max_batches,
    )
    metadata["trained_on"] = [names[index] for index in train_indices]
    metadata["validation_on"] = validation_name
    metadata["data"] = {
        "epochs": int(sum(len(recording) for recording in prepared)),
        "recordings": [
            {"name": recording.name, "epochs": len(recording), "sha256": recording.digest}
            for recording in prepared
        ],
    }
    checkpoint, onnx_path = save_checkpoint(
        model,
        metadata,
        config.artifacts_dir,
        version,
        config,
        activate=True,
        export=not args.no_onnx,
    )
    logger.info("saved %s%s", checkpoint, f" and {onnx_path}" if onnx_path else "")
    print(
        json.dumps(
            {
                "version": version,
                "checkpoint": str(checkpoint),
                "onnx": str(onnx_path) if onnx_path else None,
                "validation": metadata["training"]["raw_metrics"],
            },
            indent=2,
        )
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
