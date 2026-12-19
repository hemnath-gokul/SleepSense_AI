import { Badge } from "./Badge";
import { cn } from "../../utils/cn";

interface ConfidenceBadgeProps {
  /** Accepts either a 0–1 probability or an already-scaled percentage. */
  confidence?: number | null;
  lowConfidence?: boolean;
  className?: string;
}

const normalize = (value: number): number => {
  if (!Number.isFinite(value)) return 0;
  const scaled = value <= 1 ? value * 100 : value;
  return Math.min(100, Math.max(0, scaled));
};

/**
 * Only render a confidence value when the model actually returns one.
 * Missing values are stated plainly rather than fabricated.
 */
export const ConfidenceBadge = ({
  confidence,
  lowConfidence,
  className,
}: ConfidenceBadgeProps) => {
  if (confidence === null || confidence === undefined) {
    return (
      <Badge variant="neutral" className={cn("font-normal", className)}>
        Confidence not reported
      </Badge>
    );
  }

  const pct = normalize(confidence);
  const isLow = lowConfidence ?? pct < 60;

  return (
    <Badge
      variant={isLow ? "warning" : "success"}
      className={cn("tabular-nums", className)}
      title={`Model confidence: ${pct.toFixed(1)}%`}
    >
      <span
        aria-hidden="true"
        className={cn(
          "h-1.5 w-1.5 rounded-full",
          isLow ? "bg-warning" : "bg-success"
        )}
      />
      {pct.toFixed(1)}% confidence
    </Badge>
  );
};
