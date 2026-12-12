"""Render the measured LORO metrics into MODEL_CARD.md.

The model card is never edited by hand for numbers: this script copies the
aggregate and per-recording values out of ``audit/loro-report.json``.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

ML_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_REPORT = ML_ROOT / "audit" / "loro-report.json"
DEFAULT_CARD = ML_ROOT / "MODEL_CARD.md"
START = "<!-- LORO_METRICS_START -->"
END = "<!-- LORO_METRICS_END -->"

STAGES = ("Wake", "N1", "N2", "N3", "REM")


def _row(name: str, metrics: dict[str, object]) -> str:
    return (
        f"| {name} | {metrics['support']} | {metrics['accuracy']:.4f} | "
        f"{metrics['balanced_accuracy']:.4f} | {metrics['macro_f1']:.4f} | "
        f"{metrics['cohen_kappa']:.4f} |"
    )


def render(report: dict[str, object]) -> str:
    lines = [
        f"Generated: {report['generated_at']}  ",
        f"Protocol: {report['protocol']}  ",
        f"Recordings: {len(report['recordings'])}; epochs: {report['epochs']}",
        "",
        "### Per held-out recording (30 s epochs, Viterbi-smoothed)",
        "",
        "| Recording | Epochs | Accuracy | Balanced acc. | Macro F1 | Kappa | Raw macro F1 |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: |",
    ]
    for fold in report["folds"]:
        metrics = fold["epoch_metrics"]
        lines.append(
            f"| `{fold['recording']}` | {metrics['support']} | "
            f"{metrics['accuracy']:.4f} | {metrics['balanced_accuracy']:.4f} | "
            f"{metrics['macro_f1']:.4f} | {metrics['cohen_kappa']:.4f} | "
            f"{fold['raw']['macro_f1']:.4f} |"
        )

    aggregate = report["aggregate"]
    lines += [
        "",
        "### Aggregate across all held-out epochs",
        "",
        "| Resolution | Epochs | Accuracy | Balanced acc. | Macro F1 | Kappa |",
        "| --- | ---: | ---: | ---: | ---: | ---: |",
        _row("30 s, Viterbi-smoothed", aggregate["epoch_metrics"]),
        _row("30 s, raw argmax", aggregate["raw_epoch_metrics"]),
        _row("AASM grouping, Viterbi-smoothed", aggregate["aasm_metrics"]),
        "",
        f"Mean per-recording macro F1: **{aggregate['mean_epoch_macro_f1']:.4f}** "
        f"(sd {aggregate['std_epoch_macro_f1']:.4f}).",
        "",
        "### Per-class scores (30 s epochs, Viterbi-smoothed, all held-out nights)",
        "",
        "| Stage | Support | Precision | Recall | F1 |",
        "| --- | ---: | ---: | ---: | ---: |",
    ]
    per_class = aggregate["epoch_metrics"]["per_class"]
    for stage in STAGES:
        values = per_class[stage]
        lines.append(
            f"| {stage} | {values['support']} | {values['precision']:.4f} | "
            f"{values['recall']:.4f} | {values['f1']:.4f} |"
        )
    lines += [
        "",
        "Every test recording was excluded from training, early stopping, and",
        "temperature fitting. Viterbi smoothing uses a transition matrix estimated",
        "from training recordings only; on an unseen night it can lower macro F1",
        "relative to raw argmax, so both rows are reported.",
        "All values above come from `ml/audit/loro-report.json`.",
    ]
    return "\n".join(lines)


def inject(card_path: Path, section: str) -> None:
    text = card_path.read_text(encoding="utf-8")
    start = text.index(START) + len(START)
    end = text.index(END)
    updated = text[:start] + "\n\n" + section + "\n\n" + text[end:]
    card_path.write_text(updated, encoding="utf-8")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--report", type=Path, default=DEFAULT_REPORT)
    parser.add_argument("--card", type=Path, default=DEFAULT_CARD)
    parser.add_argument("--print", action="store_true", help="print instead of writing")
    args = parser.parse_args(argv)

    report = json.loads(args.report.read_text(encoding="utf-8"))
    if (
        report.get("complete") is not True
        or not report.get("folds")
        or not report.get("aggregate")
        or not report.get("recordings")
    ):
        raise SystemExit(
            f"{args.report} is incomplete; re-run the LORO evaluation with "
            "--resume until it reports complete: true"
        )
    section = render(report)
    if args.print:
        print(section)
    else:
        inject(args.card, section)
        print(f"updated {args.card}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
