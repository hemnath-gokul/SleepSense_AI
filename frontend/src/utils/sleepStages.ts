import type { SleepStageMeta } from "../types";

export const SLEEP_STAGES: SleepStageMeta[] = [
  {
    id: 0,
    key: "Wake",
    label: "Wake",
    shortLabel: "W",
    description: "Alert or drowsy wakefulness prior to sleep onset",
    currentRangeMa: "1-2",
    color: "var(--stage-wake)",
    lightBadgeClass: "bg-subtle text-ink-secondary border-line",
    darkBadgeClass: "",
  },
  {
    id: 1,
    key: "N1",
    label: "N1 (Light)",
    shortLabel: "N1",
    description: "Initial transition into light non-REM sleep",
    currentRangeMa: "1-1.5",
    color: "var(--stage-n1)",
    lightBadgeClass: "bg-subtle text-ink-secondary border-line",
    darkBadgeClass: "",
  },
  {
    id: 2,
    key: "N2",
    label: "N2 (Light)",
    shortLabel: "N2",
    description: "Consolidated light sleep with sleep spindles",
    currentRangeMa: "1-1.5",
    color: "var(--stage-n2)",
    lightBadgeClass: "bg-subtle text-ink-secondary border-line",
    darkBadgeClass: "",
  },
  {
    id: 3,
    key: "N3",
    label: "N3 (Deep)",
    shortLabel: "N3",
    description: "Slow-wave delta restorative sleep",
    currentRangeMa: "0.75-1.5",
    color: "var(--stage-n3)",
    lightBadgeClass: "bg-subtle text-ink-secondary border-line",
    darkBadgeClass: "",
  },
  {
    id: 4,
    key: "REM",
    label: "REM",
    shortLabel: "REM",
    description: "Rapid eye movement active dreaming stage",
    currentRangeMa: "1-2",
    color: "var(--stage-rem)",
    lightBadgeClass: "bg-subtle text-ink-secondary border-line",
    darkBadgeClass: "",
  },
];

const UNKNOWN_STAGE: SleepStageMeta = {
  id: 0,
  key: "Wake",
  label: "Unknown",
  shortLabel: "?",
  description: "Unclassified epoch",
  currentRangeMa: "0",
  color: "var(--text-muted)",
  lightBadgeClass: "bg-subtle text-ink-muted border-line",
  darkBadgeClass: "",
};

export const getStageById = (id?: number): SleepStageMeta => {
  if (typeof id !== "number") return UNKNOWN_STAGE;
  return SLEEP_STAGES.find((stage) => stage.id === id) ?? UNKNOWN_STAGE;
};

export const getStageBadgeClasses = (stage: SleepStageMeta): string =>
  `${stage.lightBadgeClass} ${stage.darkBadgeClass}`;

/** Each model epoch is 3000 samples at 100 Hz. Matches ml/sleepsense/labels.py. */
export const EPOCH_SECONDS = 30;

export const epochsToMinutes = (epochCount: number): number =>
  (epochCount * EPOCH_SECONDS) / 60;

export const formatEpochTime = (epochIndex: number): string => {
  const totalSeconds = Math.max(0, epochIndex) * EPOCH_SECONDS;
  const hours = Math.floor(totalSeconds / 3600);
  const mins = Math.floor((totalSeconds % 3600) / 60);
  const secs = (totalSeconds % 60).toString().padStart(2, "0");
  return hours > 0
    ? `${hours}:${mins.toString().padStart(2, "0")}:${secs}`
    : `${mins}:${secs}`;
};

export const formatMinutes = (value?: number): string =>
  typeof value === "number" && !Number.isNaN(value) ? value.toFixed(2) : "0.00";

export const extractFileName = (filePath?: string): string => {
  if (!filePath) return "EEG Recording";
  const parts = filePath.split("/");
  return parts[parts.length - 1] || filePath;
};

export const parseSleepRating = (rating?: string | number | null): number | null => {
  if (typeof rating === "number") return Number.isFinite(rating) ? rating : null;
  if (typeof rating === "string" && rating.trim() !== "") {
    const parsed = Number.parseFloat(rating);
    return Number.isFinite(parsed) ? parsed : null;
  }
  return null;
};

export const computeSleepRatingFromPredictions = (predictions: number[]): number | null => {
  if (!predictions.length) return null;
  const sum = predictions.reduce((acc, num) => acc + num, 0);
  return sum / predictions.length + 1;
};
