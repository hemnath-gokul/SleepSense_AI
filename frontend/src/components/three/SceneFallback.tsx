import { useId } from "react";
import { cn } from "../../utils/cn";

interface SceneFallbackProps {
  variant?: "hero" | "auth";
  className?: string;
}

/**
 * Static stand-in for the WebGL scene. Used for reduced motion, missing
 * WebGL, mobile and low-power devices so the page never depends on GPU work.
 */
export const SceneFallback = ({
  variant = "hero",
  className,
}: SceneFallbackProps) => {
  const id = useId().replace(/:/g, "");
  const glowId = `scene-glow-${id}`;
  const brainId = `scene-brain-${id}`;

  return (
    <div
      aria-hidden="true"
      className={cn(
        "relative flex h-full w-full items-center justify-center overflow-hidden",
        className
      )}
    >
      <div className="absolute inset-0 bg-[radial-gradient(circle_at_50%_45%,var(--accent-soft),transparent_62%)]" />
      <div className="absolute inset-0 grid-noise opacity-40" />

      <svg
        viewBox="0 0 520 420"
        className={cn(
          "relative h-full w-full",
          variant === "auth" ? "max-h-[320px]" : "max-h-[460px]"
        )}
        fill="none"
        role="presentation"
      >
        <defs>
          <radialGradient id={glowId} cx="50%" cy="50%" r="50%">
            <stop offset="0%" stopColor="var(--accent)" stopOpacity="0.22" />
            <stop offset="70%" stopColor="var(--accent)" stopOpacity="0.04" />
            <stop offset="100%" stopColor="var(--accent)" stopOpacity="0" />
          </radialGradient>
          <linearGradient id={brainId} x1="0" y1="0" x2="1" y2="1">
            <stop offset="0%" stopColor="var(--accent)" stopOpacity="0.55" />
            <stop offset="100%" stopColor="var(--accent)" stopOpacity="0.12" />
          </linearGradient>
        </defs>

        <circle cx="260" cy="205" r="168" fill={`url(#${glowId})`} />

        {/* Neural mesh */}
        <g stroke="var(--accent)" strokeOpacity="0.18" strokeWidth="1">
          <path d="M260 78c-44 0-78 17-96 42-15 21-18 47-10 72 9 27 31 47 60 57 15 5 31 8 46 8s31-3 46-8c29-10 51-30 60-57 8-25 5-51-10-72-18-25-52-42-96-42Z" />
          <path d="M260 82v238" />
          <path d="M188 104c26 18 44 42 52 70" />
          <path d="M332 104c-26 18-44 42-52 70" />
          <path d="M174 176c30 8 56 24 74 46" />
          <path d="M346 176c-30 8-56 24-74 46" />
          <path d="M186 250c26-14 48-20 74-20s48 6 74 20" />
          <path d="M204 296c18-24 36-36 56-36s38 12 56 36" />
          <path d="M228 126c12 16 22 28 32 36" />
          <path d="M292 126c-12 16-22 28-32 36" />
        </g>

        <g fill="var(--accent)" fillOpacity="0.55">
          {[
            [188, 104],
            [332, 104],
            [174, 176],
            [346, 176],
            [186, 250],
            [334, 250],
            [204, 296],
            [316, 296],
            [260, 82],
            [260, 320],
          ].map(([cx, cy]) => (
            <circle key={`${cx}-${cy}`} cx={cx} cy={cy} r="2.6" />
          ))}
        </g>

        {/* Brain hemisphere outline */}
        <path
          d="M260 64c-52 0-94 20-114 52-13 21-16 47-8 71 10 31 34 54 67 64 18 6 37 8 55 8s37-2 55-8c33-10 57-33 67-64 8-24 5-50-8-71-20-32-62-52-114-52Z"
          stroke="var(--accent)"
          strokeOpacity="0.5"
          strokeWidth="1.5"
        />

        {/* EEG ribbon */}
        <path
          d="M26 205h40l16-52 24 104 20-80 16 28h34"
          stroke="var(--accent)"
          strokeWidth="2.4"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
        <path
          d="M330 205h34l14-34 20 68 18-46 14 12h64"
          stroke="var(--accent)"
          strokeOpacity="0.7"
          strokeWidth="2"
          strokeLinecap="round"
          strokeLinejoin="round"
        />

        <path
          d="M260 352c-58 0-106-9-146-28"
          stroke={`url(#${brainId})`}
          strokeWidth="1"
        />
        <path
          d="M260 352c58 0 106-9 146-28"
          stroke={`url(#${brainId})`}
          strokeWidth="1"
        />
      </svg>
    </div>
  );
};
