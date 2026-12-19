import type { ReactNode } from "react";
import { Card, CardContent } from "../ui/Card";

interface KpiCardProps {
  label: string;
  value: string;
  helper?: string;
  icon: ReactNode;
}

export const KpiCard = ({ label, value, helper, icon }: KpiCardProps) => (
  <Card>
    <CardContent className="p-5">
      <div className="flex items-center justify-between gap-3">
        <span className="text-xs font-medium text-ink-muted">
          {label}
        </span>
        <span className="flex h-8 w-8 items-center justify-center rounded-md border border-line bg-subtle text-accent">
          {icon}
        </span>
      </div>
      <p className="mt-3 text-2xl font-semibold tracking-tight text-ink tabular-nums">
        {value}
      </p>
      {helper && (
        <p className="mt-1 text-xs text-ink-muted truncate">{helper}</p>
      )}
    </CardContent>
  </Card>
);
