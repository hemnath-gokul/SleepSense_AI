import { useMemo } from "react";
import { formatDateTime, formatDayMonth } from "../../utils/date";
import {
  Area,
  AreaChart,
  CartesianGrid,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import type { RecordingFile } from "../../types";
import { extractFileName, parseSleepRating } from "../../utils/sleepStages";

interface SleepTrendChartProps {
  recordings: RecordingFile[];
}

export const SleepTrendChart = ({ recordings }: SleepTrendChartProps) => {
  const data = useMemo(() => {
    return [...recordings]
      .sort(
        (a, b) =>
          new Date(a.createdAt).getTime() - new Date(b.createdAt).getTime()
      )
      .map((rec) => {
        const rating = parseSleepRating(rec.sleepRating);
        if (rating === null) return null;
        return {
          id: rec._id,
          date: formatDayMonth(rec.createdAt),
          fullDate: formatDateTime(rec.createdAt),
          fileName: extractFileName(rec.path),
          rating: Number(rating.toFixed(2)),
        };
      })
      .filter((item): item is NonNullable<typeof item> => item !== null);
  }, [recordings]);

  if (data.length === 0) {
    return (
      <div className="h-56 flex items-center justify-center text-xs text-ink-muted">
        No rated recordings available yet to plot trends.
      </div>
    );
  }

  return (
    <div
      className="w-full h-56"
      role="img"
      aria-label={`Sleep rating trend across ${data.length} recordings, from ${data[0].fullDate} to ${data[data.length - 1].fullDate}.`}
    >
      <div aria-hidden="true" className="h-full w-full">
        <ResponsiveContainer width="100%" height="100%">
        <AreaChart
          data={data}
          margin={{ top: 8, right: 12, left: -16, bottom: 4 }}
        >
          <defs>
            <linearGradient id="sleepTrendFill" x1="0" y1="0" x2="0" y2="1">
              <stop offset="5%" stopColor="var(--accent)" stopOpacity={0.28} />
              <stop offset="95%" stopColor="var(--accent)" stopOpacity={0} />
            </linearGradient>
          </defs>
          <CartesianGrid
            stroke="var(--chart-grid)"
            strokeDasharray="3 3"
            vertical={false}
          />
          <XAxis
            dataKey="date"
            stroke="var(--chart-axis)"
            tick={{ fontSize: 11, fill: "var(--chart-axis)" }}
          />
          <YAxis
            domain={[1, 5]}
            ticks={[1, 2, 3, 4, 5]}
            stroke="var(--chart-axis)"
            tick={{ fontSize: 11, fill: "var(--chart-axis)" }}
          />
          <Tooltip
            content={({ payload }) => {
              if (!payload?.[0]) return null;
              const item = payload[0].payload as (typeof data)[number];
              return (
                <div className="rounded-md border border-tooltip-line bg-tooltip px-3 py-2 text-xs text-ink shadow-md">
                  <p className="font-semibold">{item.fileName}</p>
                  <p className="text-ink-muted">{item.fullDate}</p>
                  <p className="mt-1 font-mono text-accent">
                    Sleep Rating: {item.rating.toFixed(2)} / 5.0
                  </p>
                </div>
              );
            }}
          />
          <Area
            type="monotone"
            dataKey="rating"
            stroke="var(--accent)"
            strokeWidth={2}
            fill="url(#sleepTrendFill)"
          />
        </AreaChart>
        </ResponsiveContainer>
      </div>
    </div>
  );
};
