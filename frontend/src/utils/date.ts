/**
 * Locale-aware date formatting built on Intl. Replaces the previous moment.js
 * dependency and keeps formatting consistent across the workspace.
 */

const MS_PER_MINUTE = 60_000;

const parse = (value: string | number | Date | null | undefined): Date | null => {
  if (value === null || value === undefined || value === "") return null;
  const date = value instanceof Date ? value : new Date(value);
  return Number.isNaN(date.getTime()) ? null : date;
};

/** "Mar 14" */
export const formatDayMonth = (
  value: string | number | Date | null | undefined
): string => {
  const date = parse(value);
  if (!date) return "—";
  return new Intl.DateTimeFormat(undefined, {
    month: "short",
    day: "numeric",
  }).format(date);
};

/** "Mar 14, 2026" */
export const formatFullDate = (
  value: string | number | Date | null | undefined
): string => {
  const date = parse(value);
  if (!date) return "—";
  return new Intl.DateTimeFormat(undefined, {
    month: "short",
    day: "numeric",
    year: "numeric",
  }).format(date);
};

/** "3:42 PM" */
export const formatTime = (
  value: string | number | Date | null | undefined
): string => {
  const date = parse(value);
  if (!date) return "—";
  return new Intl.DateTimeFormat(undefined, {
    hour: "numeric",
    minute: "2-digit",
  }).format(date);
};

/** "Mar 14, 2026 · 3:42 PM" */
export const formatDateTime = (
  value: string | number | Date | null | undefined
): string => {
  const date = parse(value);
  if (!date) return "—";
  return `${formatFullDate(date)} · ${formatTime(date)}`;
};

/** "2026-03-14 15:42:07" — stable, locale-independent, report-safe. */
export const formatIsoDateTime = (
  value: string | number | Date | null | undefined
): string => {
  const date = parse(value);
  if (!date) return "—";
  const pad = (part: number) => String(part).padStart(2, "0");
  return [
    `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`,
    `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`,
  ].join(" ");
};

const relativeFormatter = new Intl.RelativeTimeFormat(undefined, {
  numeric: "auto",
});

const RELATIVE_STEPS: Array<{
  unit: Intl.RelativeTimeFormatUnit;
  ms: number;
}> = [
  { unit: "year", ms: 365 * 24 * 60 * MS_PER_MINUTE },
  { unit: "month", ms: 30 * 24 * 60 * MS_PER_MINUTE },
  { unit: "week", ms: 7 * 24 * 60 * MS_PER_MINUTE },
  { unit: "day", ms: 24 * 60 * MS_PER_MINUTE },
  { unit: "hour", ms: 60 * MS_PER_MINUTE },
  { unit: "minute", ms: MS_PER_MINUTE },
];

/** "3 hours ago", "yesterday", "just now" */
export const formatRelative = (
  value: string | number | Date | null | undefined,
  now: Date = new Date()
): string => {
  const date = parse(value);
  if (!date) return "—";

  const diffMs = date.getTime() - now.getTime();
  if (Math.abs(diffMs) < MS_PER_MINUTE) return "just now";

  for (const { unit, ms } of RELATIVE_STEPS) {
    const delta = diffMs / ms;
    if (Math.abs(delta) >= 1) {
      return relativeFormatter.format(Math.round(delta), unit);
    }
  }

  return relativeFormatter.format(Math.round(diffMs / 1000), "second");
};
