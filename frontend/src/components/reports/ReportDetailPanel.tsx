import { useState } from "react";
import { formatDateTime, formatIsoDateTime } from "../../utils/date";
import { Check, Copy, Download, Printer, Star } from "lucide-react";
import type { AnalysisSession, RecordingFile } from "../../types";
import { StageDistributionChart } from "../charts/StageDistributionChart";
import { Badge } from "../ui/Badge";
import { Button } from "../ui/Button";
import { Card, CardContent, CardHeader, CardTitle } from "../ui/Card";
import {
  epochsToMinutes,
  extractFileName,
  parseSleepRating,
  SLEEP_STAGES,
} from "../../utils/sleepStages";

interface ReportDetailPanelProps {
  recording: RecordingFile;
  matchingSession: AnalysisSession | null;
}

export const ReportDetailPanel = ({
  recording,
  matchingSession,
}: ReportDetailPanelProps) => {
  const [copied, setCopied] = useState(false);

  const fileName = extractFileName(recording.path);
  const rating = parseSleepRating(recording.sleepRating);
  const reportText = recording.report || "No report text recorded.";

  const stageFrequencies = (() => {
    if (matchingSession?.labelFrequency) {
      return {
        freq: matchingSession.labelFrequency,
        totalMinutes: epochsToMinutes(matchingSession.predictions.length),
        epochs: matchingSession.predictions.length,
      };
    }
    if (recording.predictions && recording.predictions.length > 0) {
      const freq: Partial<Record<(typeof SLEEP_STAGES)[number]["key"], number>> =
        {};
      for (const id of recording.predictions) {
        const stage = SLEEP_STAGES.find((s) => s.id === id);
        if (stage) {
          freq[stage.key] = (freq[stage.key] ?? 0) + epochsToMinutes(1);
        }
      }
      return {
        freq,
        totalMinutes: epochsToMinutes(recording.predictions.length),
        epochs: recording.predictions.length,
      };
    }
    return null;
  })();

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(reportText);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      setCopied(false);
    }
  };

  const handleDownload = () => {
    const header = [
      `SleepSense AI — Clinical Sleep Report`,
      `Recording: ${fileName}`,
      `Date: ${formatIsoDateTime(recording.createdAt)}`,
      `Sleep Rating: ${rating !== null ? `${rating.toFixed(2)} / 5.0` : "N/A"}`,
      `------------------------------------------------------------`,
      "",
    ].join("\n");

    const blob = new Blob([header + reportText], {
      type: "text/plain;charset=utf-8",
    });
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = `${fileName.replace(/\.pt$/i, "")}-sleep-report.txt`;
    document.body.appendChild(link);
    link.click();
    link.remove();
    URL.revokeObjectURL(url);
  };

  return (
    <Card className="print-only-container">
      <CardHeader>
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-2">
            <CardTitle className="truncate">{fileName}</CardTitle>
            {rating !== null && (
              <Badge variant="info" className="tabular-nums">
                <Star className="h-3 w-3" />
                Rating {rating.toFixed(2)} / 5.0
              </Badge>
            )}
          </div>
          <p className="mt-1 text-xs text-ink-muted">
            Generated {formatDateTime(recording.createdAt)}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2 no-print">
          <Button variant="outline" size="sm" onClick={handleCopy}>
            {copied ? (
              <>
                <Check className="h-3.5 w-3.5 text-success" />
                Copied
              </>
            ) : (
              <>
                <Copy className="h-3.5 w-3.5" />
                Copy
              </>
            )}
          </Button>
          <Button variant="outline" size="sm" onClick={handleDownload}>
            <Download className="h-3.5 w-3.5" />
            Download .txt
          </Button>
          <Button variant="outline" size="sm" onClick={() => window.print()}>
            <Printer className="h-3.5 w-3.5" />
            Print
          </Button>
        </div>
      </CardHeader>

      <CardContent className="space-y-6">
        {/* Recorded Metrics & Stage Summary (only from real recorded data) */}
        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <div className="rounded-md border border-line bg-canvas p-3">
            <p className="text-[11px] font-medium text-ink-muted">
              Recorded Sleep Rating
            </p>
            <p className="mt-1 text-lg font-semibold tabular-nums text-ink">
              {rating !== null ? `${rating.toFixed(2)} / 5.0` : "N/A"}
            </p>
          </div>
          <div className="rounded-md border border-line bg-canvas p-3">
            <p className="text-[11px] font-medium text-ink-muted">
              Report Source
            </p>
            <p className="mt-1 text-sm font-semibold text-ink">
              Gemini 2.5 Flash
            </p>
          </div>
          <div className="rounded-md border border-line bg-canvas p-3">
            <p className="text-[11px] font-medium text-ink-muted">
              Epoch Sequence
            </p>
            <p className="mt-1 text-sm font-semibold tabular-nums text-ink">
              {stageFrequencies
                ? `${stageFrequencies.epochs} epochs (${stageFrequencies.totalMinutes.toFixed(
                    1
                  )} min)`
                : "Summary persisted"}
            </p>
          </div>
        </div>

        {stageFrequencies && (
          <div className="rounded-md border border-line bg-canvas p-4">
            <p className="text-xs font-semibold text-ink mb-3">
              Sleep-Stage Summary
            </p>
            <StageDistributionChart
              labelFrequency={stageFrequencies.freq}
              totalMinutes={stageFrequencies.totalMinutes}
            />
          </div>
        )}

        {/* AI Report Narrative */}
        <div>
          <h3 className="text-xs font-semibold uppercase tracking-wider text-ink-muted mb-2.5">
            AI Sleep Quality Report
          </h3>
          <div className="rounded-md border border-line bg-canvas p-4 sm:p-5 text-sm text-ink leading-relaxed whitespace-pre-line">
            {reportText}
          </div>
        </div>
      </CardContent>
    </Card>
  );
};
