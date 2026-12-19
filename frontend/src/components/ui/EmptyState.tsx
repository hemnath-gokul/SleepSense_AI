import type { ReactNode } from "react";
import { cn } from "../../utils/cn";

interface EmptyStateProps {
  icon: ReactNode;
  title: string;
  description: string;
  action?: ReactNode;
  className?: string;
}

export const EmptyState = ({
  icon,
  title,
  description,
  action,
  className,
}: EmptyStateProps) => (
  <div
    className={cn(
      "rounded-lg border border-dashed border-line-strong bg-surface px-6 py-12 text-center",
      className
    )}
  >
    <div className="mx-auto mb-3 flex h-11 w-11 items-center justify-center rounded-lg border border-line bg-subtle text-accent">
      {icon}
    </div>
    <h3 className="text-sm font-semibold text-ink">{title}</h3>
    <p className="mx-auto mt-1.5 max-w-md text-xs leading-relaxed text-ink-muted">
      {description}
    </p>
    {action && <div className="mt-5">{action}</div>}
  </div>
);
