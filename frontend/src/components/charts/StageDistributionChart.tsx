import type { SleepStageKey } from "../../types";
import { SLEEP_STAGES, formatMinutes } from "../../utils/sleepStages";

interface StageDistributionChartProps {
  labelFrequency: Partial<Record<SleepStageKey, number>>;
  totalMinutes: number;
}

export const StageDistributionChart = ({
  labelFrequency,
  totalMinutes,
}: StageDistributionChartProps) => {
  const summary = SLEEP_STAGES.map(
    (stage) => `${stage.label} ${formatMinutes(labelFrequency?.[stage.key] ?? 0)} min`
  ).join(", ");

  return (
    <div
      className="space-y-3.5"
      role="img"
      aria-label={`Sleep stage duration breakdown: ${summary}.`}
    >
      {SLEEP_STAGES.map((stage) => {
        const mins = labelFrequency?.[stage.key] ?? 0;
        const pct =
          totalMinutes > 0 ? Math.min(100, (mins / totalMinutes) * 100) : 0;

        return (
          <div key={stage.id} className="space-y-1.5">
            <div className="flex items-center justify-between text-xs">
              <div className="flex items-center gap-2 min-w-0">
                <span
                  className="h-2.5 w-2.5 rounded-xs shrink-0"
                  style={{ backgroundColor: stage.color }}
                />
                <span className="font-medium text-ink truncate">
                  {stage.label}
                </span>
              </div>
              <span className="font-mono text-ink-secondary tabular-nums shrink-0">
                {formatMinutes(mins)} min ({pct.toFixed(0)}%)
              </span>
            </div>
            <div className="h-2 w-full rounded-full bg-subtle overflow-hidden">
              <div
                className="h-full rounded-full transition-all duration-300"
                style={{
                  width: `${pct}%`,
                  backgroundColor: stage.color,
                }}
              />
            </div>
          </div>
        );
      })}
    </div>
  );
};
