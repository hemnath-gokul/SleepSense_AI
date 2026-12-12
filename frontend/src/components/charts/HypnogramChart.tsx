import { useMemo } from "react";
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import { formatEpochTime, getStageById } from "../../utils/sleepStages";

interface HypnogramChartProps {
  predictions: number[];
  page: number;
  pageSize: number;
  activeEpochIndex?: number;
  onSelectEpoch?: (epochIndex: number) => void;
}

export const HypnogramChart = ({
  predictions,
  page,
  pageSize,
  activeEpochIndex,
  onSelectEpoch,
}: HypnogramChartProps) => {
  const data = useMemo(() => {
    const start = page * pageSize;
    const end = start + pageSize;
    return predictions.slice(start, end).map((stageId, offset) => {
      const epochIndex = start + offset;
      const stage = getStageById(stageId);
      return {
        epochIndex,
        epochLabel: `#${epochIndex + 1}`,
        time: formatEpochTime(epochIndex),
        stageKey: stage.shortLabel,
        stageLabel: stage.label,
        value: stageId + 1,
        color: stage.color,
      };
    });
  }, [predictions, page, pageSize]);

  return (
    <div
      className="w-full h-64"
      role="img"
      aria-label={`Hypnogram from epoch ${page * pageSize + 1} to ${Math.min(
        (page + 1) * pageSize,
        predictions.length
      )}. ${data.length} staged epochs shown.`}
    >
      <div aria-hidden="true" className="h-full w-full">
        <ResponsiveContainer width="100%" height="100%">
        <BarChart
          data={data}
          margin={{ top: 8, right: 8, left: -12, bottom: 4 }}
        >
          <CartesianGrid
            stroke="var(--chart-grid)"
            strokeDasharray="3 3"
            vertical={false}
          />
          <XAxis
            dataKey="time"
            stroke="var(--chart-axis)"
            tick={{ fontSize: 11, fill: "var(--chart-axis)" }}
          />
          <YAxis
            domain={[0, 5]}
            ticks={[1, 2, 3, 4, 5]}
            tickFormatter={(val: number) => getStageById(val - 1).shortLabel}
            stroke="var(--chart-axis)"
            tick={{ fontSize: 11, fill: "var(--chart-axis)" }}
          />
          <Tooltip
            cursor={{ fill: "var(--accent-soft)" }}
            content={({ payload }) => {
              if (!payload?.[0]) return null;
              const item = payload[0].payload as (typeof data)[number];
              return (
                <div className="rounded-md border border-tooltip-line bg-tooltip px-3 py-2 text-xs text-ink shadow-md">
                  <p className="font-semibold">
                    Epoch {item.epochLabel} · {item.time}
                  </p>
                  <p className="mt-0.5 text-ink-secondary">
                    Stage: {item.stageLabel}
                  </p>
                </div>
              );
            }}
          />
          <Bar
            dataKey="value"
            radius={[3, 3, 0, 0]}
            onClick={(entry) => {
              if (onSelectEpoch && typeof entry?.epochIndex === "number") {
                onSelectEpoch(entry.epochIndex);
              }
            }}
          >
            {data.map((entry) => {
              const isSelected = entry.epochIndex === activeEpochIndex;
              return (
                <Cell
                  key={`cell-${entry.epochIndex}`}
                  fill={entry.color}
                  fillOpacity={
                    activeEpochIndex === undefined || isSelected ? 1 : 0.65
                  }
                  stroke={isSelected ? "var(--text-primary)" : "none"}
                  strokeWidth={isSelected ? 1.5 : 0}
                  className={onSelectEpoch ? "cursor-pointer" : undefined}
                />
              );
            })}
          </Bar>
        </BarChart>
        </ResponsiveContainer>
      </div>
    </div>
  );
};
