import { Loader2, RefreshCw, ServerCrash, ServerOff } from "lucide-react";
import { Button } from "./Button";
import { cn } from "../../utils/cn";

export type ServerState = "idle" | "ready" | "waking" | "error";

interface ServerWakingBannerProps {
  state: ServerState;
  message?: string;
  onRetry?: () => void;
  className?: string;
}

/**
 * Friendly cold-start state for free-tier hosting. The backend may take
 * 20–60s to boot; we explain that instead of showing a raw network error.
 */
export const ServerWakingBanner = ({
  state,
  message,
  onRetry,
  className,
}: ServerWakingBannerProps) => {
  if (state === "idle" || state === "ready") return null;

  const isError = state === "error";

  return (
    <div
      role={isError ? "alert" : "status"}
      aria-live="polite"
      className={cn(
        "flex flex-wrap items-center gap-3 rounded-lg border px-4 py-3 text-sm",
        isError
          ? "border-danger/40 bg-danger-soft text-ink"
          : "border-warning/40 bg-warning-soft text-ink",
        className
      )}
    >
      <span
        className={cn(
          "flex h-8 w-8 shrink-0 items-center justify-center rounded-md",
          isError
            ? "bg-danger/10 text-danger"
            : "bg-warning/10 text-warning"
        )}
      >
        {isError ? (
          <ServerOff className="h-4 w-4" aria-hidden="true" />
        ) : (
          <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
        )}
      </span>

      <div className="min-w-0 flex-1">
        <p className="font-medium">
          {isError ? "Service unreachable" : "Waking up the analysis server"}
        </p>
        <p className="mt-0.5 text-xs text-ink-muted">
          {message ??
            (isError
              ? "We could not reach the server. Check your connection and try again."
              : "The free-tier server sleeps when idle. First request can take up to a minute.")}
        </p>
      </div>

      {onRetry && (
        <Button variant="outline" size="sm" onClick={onRetry}>
          {isError ? (
            <ServerCrash className="h-3.5 w-3.5" aria-hidden="true" />
          ) : (
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          )}
          Retry
        </Button>
      )}
    </div>
  );
};
