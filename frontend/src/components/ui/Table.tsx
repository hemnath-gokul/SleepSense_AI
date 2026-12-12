import type {
  HTMLAttributes,
  TdHTMLAttributes,
  ThHTMLAttributes,
} from "react";
import { cn } from "../../utils/cn";

/**
 * Semantic table primitives. The wrapper handles horizontal overflow so
 * clinical data tables stay usable on narrow screens.
 */
export const Table = ({
  className,
  ...props
}: HTMLAttributes<HTMLTableElement>) => (
  <div className="w-full overflow-x-auto">
    <table
      className={cn(
        "w-full border-collapse text-sm text-ink",
        "caption-bottom",
        className
      )}
      {...props}
    />
  </div>
);

export const TableHeader = ({
  className,
  ...props
}: HTMLAttributes<HTMLTableSectionElement>) => (
  <thead className={cn("border-b border-line", className)} {...props} />
);

export const TableBody = ({
  className,
  ...props
}: HTMLAttributes<HTMLTableSectionElement>) => (
  <tbody className={cn("divide-y divide-line", className)} {...props} />
);

export const TableRow = ({
  className,
  ...props
}: HTMLAttributes<HTMLTableRowElement>) => (
  <tr
    className={cn(
      "transition-colors hover:bg-subtle/70 data-[state=selected]:bg-accent-soft",
      className
    )}
    {...props}
  />
);

export const TableHead = ({
  className,
  scope = "col",
  ...props
}: ThHTMLAttributes<HTMLTableCellElement>) => (
  <th
    scope={scope}
    className={cn(
      "h-10 whitespace-nowrap px-3 text-left align-middle",
      "text-[11px] font-semibold uppercase tracking-wide text-ink-muted",
      className
    )}
    {...props}
  />
);

export const TableCell = ({
  className,
  ...props
}: TdHTMLAttributes<HTMLTableCellElement>) => (
  <td
    className={cn("px-3 py-3 align-middle text-ink-secondary", className)}
    {...props}
  />
);

export const TableCaption = ({
  className,
  ...props
}: HTMLAttributes<HTMLTableCaptionElement>) => (
  <caption
    className={cn("mt-3 text-xs text-ink-muted", className)}
    {...props}
  />
);
