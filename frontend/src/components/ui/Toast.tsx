import { AlertCircle, CheckCircle2, Info, X } from "lucide-react";
import { cn } from "../../utils/cn";

export type ToastVariant = "success" | "error" | "info";

interface ToastProps {
  title: string;
  description?: string;
  variant?: ToastVariant;
  onDismiss?: () => void;
  className?: string;
}

const VARIANT_BORDER: Record<ToastVariant, string> = {
  success: "border-success/40",
  error: "border-danger/40",
  info: "border-accent/40",
};

export const Toast = ({
  title,
  description,
  variant = "info",
  onDismiss,
  className,
}: ToastProps) => {
  const Icon =
    variant === "success"
      ? CheckCircle2
      : variant === "error"
        ? AlertCircle
        : Info;

  return (
    <div
      role={variant === "error" ? "alert" : "status"}
      className={cn(
        "pointer-events-auto flex items-start gap-3 rounded-lg border p-3.5 shadow-lg",
        "bg-elevated text-ink",
        VARIANT_BORDER[variant],
        className
      )}
    >
      <Icon
        aria-hidden="true"
        className={cn(
          "mt-0.5 h-4 w-4 shrink-0",
          variant === "success" && "text-success",
          variant === "error" && "text-danger",
          variant === "info" && "text-accent"
        )}
      />
      <div className="min-w-0 flex-1">
        <p className="text-sm font-medium leading-snug">{title}</p>
        {description && (
          <p className="mt-0.5 text-xs leading-relaxed text-ink-muted">
            {description}
          </p>
        )}
      </div>
      {onDismiss && (
        <button
          type="button"
          onClick={onDismiss}
          aria-label="Dismiss notification"
          className="cursor-pointer rounded p-1 text-ink-muted hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-focus/60"
        >
          <X className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
      )}
    </div>
  );
};
