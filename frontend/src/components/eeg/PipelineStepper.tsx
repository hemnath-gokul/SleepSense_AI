import { Check, Loader2 } from "lucide-react";
import { cn } from "../../utils/cn";

export interface PipelineStepItem {
  id: number;
  label: string;
  detail: string;
}

interface PipelineStepperProps {
  steps: PipelineStepItem[];
  currentStep: number;
  uploadPercent: number;
}

export const PipelineStepper = ({
  steps,
  currentStep,
  uploadPercent,
}: PipelineStepperProps) => {
  return (
    <div className="space-y-4">
      <div className="space-y-1.5">
        <div className="flex items-center justify-between text-xs">
          <span className="font-medium text-ink-secondary">
            {currentStep === 1
              ? "Uploading EEG tensor..."
              : currentStep === 2
              ? "Running CNN-LSTM sleep staging..."
              : currentStep === 3
              ? "Generating Gemini sleep report..."
              : "Persisting analysis record..."}
          </span>
          <span className="font-mono text-ink-muted tabular-nums">
            {uploadPercent}%
          </span>
        </div>
        <div className="h-1.5 w-full rounded-full bg-subtle overflow-hidden">
          <div
            className="h-full rounded-full bg-accent transition-all duration-200"
            style={{
              width: `${Math.max(uploadPercent, currentStep * 20)}%`,
            }}
          />
        </div>
      </div>

      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
        {steps.map((step) => {
          const isDone = currentStep > step.id;
          const isActive = currentStep === step.id;
          return (
            <div
              key={step.id}
              className={cn(
                "rounded-md border px-3.5 py-2.5 transition-colors",
                isDone
                  ? "border-success/40 bg-success-soft text-success"
                  : isActive
                  ? "border-accent/50 bg-accent-soft text-accent"
                  : "border-line bg-canvas text-ink-muted"
              )}
            >
              <div className="flex items-center gap-2 text-xs font-semibold">
                {isDone ? (
                  <Check className="h-3.5 w-3.5 shrink-0" />
                ) : isActive ? (
                  <Loader2 className="h-3.5 w-3.5 shrink-0 animate-spin" />
                ) : (
                  <span className="font-mono text-[11px]">{step.id}.</span>
                )}
                <span className="truncate">{step.label}</span>
              </div>
              <p className="mt-0.5 text-[11px] opacity-80 truncate">
                {step.detail}
              </p>
            </div>
          );
        })}
      </div>
    </div>
  );
};
