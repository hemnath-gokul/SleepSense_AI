import { useMemo } from "react";
import {
  CartesianGrid,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";

interface EEGWaveformChartProps {
  samples: number[];
  strokeColor: string;
}

export const EEGWaveformChart = ({
  samples,
  strokeColor,
}: EEGWaveformChartProps) => {
  const chartData = useMemo(
    () =>
      samples.map((value, idx) => ({
        sampleIdx: idx,
        value,
      })),
    [samples]
  );

  return (
    <div
      className="w-full h-64 sm:h-80"
      role="img"
      aria-label={`EEG waveform with ${samples.length} samples for the selected epoch.`}
    >
      <div aria-hidden="true" className="h-full w-full">
        <ResponsiveContainer width="100%" height="100%">
        <LineChart
          data={chartData}
          margin={{ top: 8, right: 12, left: 0, bottom: 16 }}
        >
          <CartesianGrid
            stroke="var(--chart-grid)"
            strokeDasharray="3 3"
            vertical={false}
          />
          <XAxis
            dataKey="sampleIdx"
            stroke="var(--chart-axis)"
            tick={{ fontSize: 11, fill: "var(--chart-axis)" }}
            label={{
              value: "Sample Index (30 s epoch @ 100 Hz)",
              position: "insideBottom",
              offset: -8,
              fill: "var(--chart-axis)",
              fontSize: 11,
            }}
          />
          <YAxis
            stroke="var(--chart-axis)"
            tick={{ fontSize: 11, fill: "var(--chart-axis)" }}
            width={56}
          />
          <Tooltip
            contentStyle={{
              backgroundColor: "var(--tooltip-bg)",
              border: "1px solid var(--tooltip-border)",
              borderRadius: "6px",
              color: "var(--text-primary)",
              fontSize: "12px",
            }}
            labelFormatter={(val) => `Sample #${val}`}
            formatter={(val) => [Number(val).toFixed(4), "Amplitude"]}
          />
          <Line
            type="monotone"
            dataKey="value"
            stroke={strokeColor}
            strokeWidth={1.75}
            dot={false}
            isAnimationActive={false}
          />
        </LineChart>
        </ResponsiveContainer>
      </div>
    </div>
  );
};
