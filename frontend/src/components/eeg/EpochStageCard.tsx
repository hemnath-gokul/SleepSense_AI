import { RefreshCw } from "lucide-react";
import type { SleepStageMeta } from "../../types";
import { getStageBadgeClasses } from "../../utils/sleepStages";
import { Card, CardContent } from "../ui/Card";
import { Button } from "../ui/Button";

interface EpochStageCardProps {
  epochIndex: number;
  totalEpochs: number;
  stage: SleepStageMeta;
  onCycleStage: () => void;
}

export const EpochStageCard = ({
  epochIndex,
  totalEpochs,
  stage,
  onCycleStage,
}: EpochStageCardProps) => (
  <Card>
    <CardContent className="p-5 flex flex-col justify-between h-full gap-4">
      <div className="space-y-2">
        <div className="flex items-center justify-between gap-2">
          <span className="text-xs font-medium text-ink-muted">
            Active Epoch ({epochIndex + 1} / {totalEpochs})
          </span>
          <span
            className={`inline-flex items-center rounded-md border px-2 py-0.5 text-xs font-semibold ${getStageBadgeClasses(
              stage
            )}`}
          >
            {stage.label}
          </span>
        </div>
        <p className="text-xs text-ink-muted leading-relaxed">
          {stage.description}
        </p>
      </div>

      <div className="pt-2 border-t border-line">
        <Button
          variant="outline"
          size="sm"
          onClick={onCycleStage}
          className="w-full"
        >
          <RefreshCw className="h-3.5 w-3.5" />
          Cycle Stage Override
        </Button>
      </div>
    </CardContent>
  </Card>
);
