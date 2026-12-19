import { useMemo } from "react";
import { SLEEP_STAGES } from "../../utils/sleepStages";
import type { SleepStageKey } from "../../types";
import { cn } from "../../utils/cn";

interface StageDonutProps {
  frequency: Partial<Record<SleepStageKey, number>>;
  height?: number;
  className?: string;
  /** Unit shown under the center total, e.g. "Epochs" or "min". */
  unitLabel?: string;
  /** Formats the center total. */
  formatValue?: (value: number) => string;
}

const RADIUS = 70;
const CIRCUMFERENCE = 2 * Math.PI * RADIUS;

/**
 * Pure-SVG donut. Rendering the ring directly avoids Recharts' decorative
 * sectors, which add unlabelled `role="img"` paths that fail accessibility
 * audits. The surrounding figure carries the accessible summary instead.
 */
export const StageDonut = ({
  frequency,
  height = 220,
  className,
  unitLabel = "Epochs",
  formatValue,
}: StageDonutProps) => {
  const { data, total, summary, segments } = useMemo(() => {
    const rows = SLEEP_STAGES.map((stage) => ({
      name: stage.label,
      short: stage.shortLabel,
      value: frequency[stage.key] ?? 0,
      color: stage.color,
    })).filter((row) => row.value > 0);

    const sum = rows.reduce((acc, row) => acc + row.value, 0);

    let cursor = 0;
    const arcs = rows.map((row) => {
      const fraction = sum > 0 ? row.value / sum : 0;
      const dash = fraction * CIRCUMFERENCE;
      const segment = {
        ...row,
        dasharray: `${dash} ${CIRCUMFERENCE - dash}`,
        dashoffset: -cursor * CIRCUMFERENCE,
      };
      cursor += fraction;
      return segment;
    });

    const label = rows
      .map(
        (row) =>
          `${row.name} ${sum > 0 ? ((row.value / sum) * 100).toFixed(1) : "0.0"}%`
      )
      .join(", ");

    return { data: rows, total: sum, summary: label, segments: arcs };
  }, [frequency]);

  if (data.length === 0) {
    return (
      <div
        className={cn(
          "flex h-52 items-center justify-center rounded-lg border border-dashed border-line-strong bg-subtle/40 px-6 text-center text-xs text-ink-muted",
          className
        )}
      >
        No staged epochs yet. Run an analysis to populate the distribution.
      </div>
    );
  }

  const displayValue = (value: number) =>
    formatValue ? formatValue(value) : value.toLocaleString();

  return (
    <figure
      role="img"
      aria-label={`Sleep stage distribution. ${displayValue(total)} ${unitLabel} total. ${summary}.`}
      className={cn("w-full", className)}
    >
      <div className="relative" style={{ height }}>
        <svg
          viewBox="0 0 200 200"
          className="h-full w-full overflow-visible"
          aria-hidden="true"
          focusable="false"
        >
          <circle
            cx="100"
            cy="100"
            r={RADIUS}
            fill="none"
            stroke="var(--bg-subtle)"
            strokeWidth="26"
          />
          {segments.map((segment) => (
            <circle
              key={segment.name}
              cx="100"
              cy="100"
              r={RADIUS}
              fill="none"
              stroke={segment.color}
              strokeWidth="26"
              strokeDasharray={segment.dasharray}
              strokeDashoffset={segment.dashoffset}
              transform="rotate(-90 100 100)"
            />
          ))}
        </svg>

        <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center">
          <span className="tabular text-2xl font-semibold tracking-tight text-ink">
            {displayValue(total)}
          </span>
          <span className="text-[11px] font-medium uppercase tracking-wide text-ink-muted">
            {unitLabel}
          </span>
        </div>
      </div>

      <figcaption className="mt-3 grid grid-cols-1 gap-x-4 gap-y-1.5 sm:grid-cols-2">
        {data.map((row) => (
          <div
            key={row.name}
            className="flex items-center justify-between gap-2 text-xs"
          >
            <span className="flex min-w-0 items-center gap-2 text-ink-secondary">
              <span
                aria-hidden="true"
                className="h-2 w-2 shrink-0 rounded-full"
                style={{ backgroundColor: row.color }}
              />
              <span className="truncate">{row.name}</span>
            </span>
            <span className="tabular shrink-0 font-medium text-ink">
              {total > 0 ? ((row.value / total) * 100).toFixed(1) : "0.0"}%
            </span>
          </div>
        ))}
      </figcaption>
    </figure>
  );
};
