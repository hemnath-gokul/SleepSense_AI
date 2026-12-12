import { forwardRef, type InputHTMLAttributes } from "react";
import { cn } from "../../utils/cn";

export const Input = forwardRef<
  HTMLInputElement,
  InputHTMLAttributes<HTMLInputElement>
>(({ className, ...props }, ref) => (
  <input
    ref={ref}
    className={cn(
      "h-9 w-full rounded-md border border-line-strong bg-canvas px-3 text-sm text-ink",
      "placeholder:text-ink-muted",
      "focus:border-accent focus:outline-none focus:ring-2 focus:ring-accent/25",
      "disabled:cursor-not-allowed disabled:opacity-50",
      "aria-[invalid=true]:border-danger aria-[invalid=true]:ring-danger/20",
      className
    )}
    {...props}
  />
));

Input.displayName = "Input";
