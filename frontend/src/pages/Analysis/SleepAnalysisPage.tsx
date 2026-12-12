import { useEffect, useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { formatDateTime } from "../../utils/date";
import {
  Activity,
  ChevronLeft,
  ChevronRight,
  Clock,
  FileText,
  Layers,
  Pause,
  Play,
  Star,
  Upload,
} from "lucide-react";
import { EEGWaveformChart } from "../../components/charts/EEGWaveformChart";
import { HypnogramChart } from "../../components/charts/HypnogramChart";
import { StageDistributionChart } from "../../components/charts/StageDistributionChart";
import { KpiCard } from "../../components/dashboard/KpiCard";
import { StimulationCueCard } from "../../components/eeg/StimulationCueCard";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "../../components/ui/Card";
import { EmptyState } from "../../components/ui/EmptyState";
import { useAnalysisSession } from "../../hooks/useAnalysisSession";
import { usePreferences } from "../../hooks/usePreferences";
import {
  SLEEP_STAGES,
  epochsToMinutes,
  formatEpochTime,
  formatMinutes,
  getStageBadgeClasses,
  getStageById,
} from "../../utils/sleepStages";

const SleepAnalysisPage = () => {
  const { session, cycleEpochStage } = useAnalysisSession();
  const { preferences } = usePreferences();

  const [activeEpochIndex, setActiveEpochIndex] = useState(0);
  const [isPlaying, setIsPlaying] = useState(preferences.autoPlayWaveform);
  const [timelinePage, setTimelinePage] = useState(0);

  const epochWindowSize = preferences.epochsPerWindow || 20;
  const predictions = useMemo(() => session?.predictions ?? [], [session]);
  const samples = useMemo(() => session?.samples ?? [], [session]);

  useEffect(() => {
    setActiveEpochIndex(0);
    setTimelinePage(0);
    setIsPlaying(preferences.autoPlayWaveform && samples.length > 1);
  }, [session?.analyzedAt, samples.length, preferences.autoPlayWaveform]);

  useEffect(() => {
    if (!isPlaying || samples.length <= 1) return undefined;
    const timer = window.setInterval(() => {
      setActiveEpochIndex((prev) => {
        if (prev < samples.length - 1) return prev + 1;
        setIsPlaying(false);
        return prev;
      });
    }, 3000);
    return () => window.clearInterval(timer);
  }, [isPlaying, samples.length]);

  if (!session || predictions.length === 0) {
    return (
      <EmptyState
        icon={<Activity className="h-5 w-5" />}
        title="No EEG analysis loaded"
        description="Upload an EEG recording to inspect live 30-second waveforms, hypnogram timelines, stage durations, and stimulation current cues."
        action={
          <Link to="/upload">
            <Button>
              <Upload className="h-4 w-4" />
              Upload EEG Recording
            </Button>
          </Link>
        }
      />
    );
  }

  const totalEpochs = predictions.length;
  const totalMinutes = epochsToMinutes(totalEpochs);
  const totalTimelinePages = Math.max(
    1,
    Math.ceil(totalEpochs / epochWindowSize)
  );
  const activeStage = getStageById(predictions[activeEpochIndex]);

  const dominantStage = (() => {
    let best = SLEEP_STAGES[0];
    let bestMinutes = -1;
    for (const stage of SLEEP_STAGES) {
      const mins = session.labelFrequency?.[stage.key] ?? 0;
      if (mins > bestMinutes) {
        bestMinutes = mins;
        best = stage;
      }
    }
    return { stage: best, minutes: Math.max(0, bestMinutes) };
  })();

  const maxScrubIndex = totalEpochs - 1;

  return (
    <div className="space-y-6">
      {/* Recording Metadata Header */}
      <Card>
        <CardContent className="p-5 flex flex-col md:flex-row md:items-center md:justify-between gap-4">
          <div className="space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="text-base font-semibold text-ink">
                {session.fileName}
              </h2>
              <Badge variant="info">
                {session.totalTrials} total trials · 30 s epochs
              </Badge>
            </div>
            <p className="text-xs text-ink-muted">
              Analyzed {formatDateTime(session.analyzedAt)}
              {session.fileSizeBytes
                ? ` · ${(session.fileSizeBytes / (1024 * 1024)).toFixed(2)} MB`
                : ""}
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {session.report && (
              <Link
                to={
                  session.recordingId
                    ? `/reports?id=${encodeURIComponent(session.recordingId)}`
                    : "/reports"
                }
              >
                <Button variant="outline" size="sm">
                  <FileText className="h-3.5 w-3.5" />
                  View AI Report
                </Button>
              </Link>
            )}
            <Link to="/upload">
              <Button size="sm">
                <Upload className="h-3.5 w-3.5" />
                Analyze Another
              </Button>
            </Link>
          </div>
        </CardContent>
      </Card>

      {/* Top Metrics + Stimulation Cue */}
      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
        <KpiCard
          label="Sleep Rating"
          value={
            session.sleepRating !== null
              ? `${session.sleepRating.toFixed(2)} / 5.0`
              : "—"
          }
          helper="Mean stage depth index + 1"
          icon={<Star className="h-4 w-4" />}
        />
        <KpiCard
          label="Analyzed Duration"
          value={`${totalMinutes.toFixed(1)} min`}
          helper={`${totalEpochs} epochs of 30 s`}
          icon={<Clock className="h-4 w-4" />}
        />
        <KpiCard
          label="Dominant Stage"
          value={dominantStage.stage.label}
          helper={`${formatMinutes(dominantStage.minutes)} min recorded`}
          icon={<Layers className="h-4 w-4" />}
        />
        <StimulationCueCard
          epochIndex={activeEpochIndex}
          totalEpochs={totalEpochs}
          stage={activeStage}
          onCycleStage={() => cycleEpochStage(activeEpochIndex)}
        />
      </div>

      {/* Live EEG Waveform Card */}
      <Card>
        <CardHeader>
          <div>
            <div className="flex flex-wrap items-center gap-2.5">
              <CardTitle>EEG Signal Waveform</CardTitle>
              <span
                className={`inline-flex items-center rounded-md border px-2 py-0.5 text-xs font-medium ${getStageBadgeClasses(
                  activeStage
                )}`}
              >
                {activeStage.label}
              </span>
            </div>
            <CardDescription className="mt-1 tabular-nums">
              Epoch {activeEpochIndex + 1} of {totalEpochs} · Timestamp{" "}
              {formatEpochTime(activeEpochIndex)}
            </CardDescription>
          </div>

          <div className="flex items-center gap-2">
            <Button
              variant="outline"
              size="icon"
              disabled={activeEpochIndex === 0}
              onClick={() => {
                setIsPlaying(false);
                setActiveEpochIndex((prev) => Math.max(0, prev - 1));
              }}
              aria-label="Previous epoch"
            >
              <ChevronLeft className="h-4 w-4" />
            </Button>

            {samples.length > 0 && (
              <Button
                size="sm"
                onClick={() => {
                  if (!isPlaying && activeEpochIndex >= samples.length - 1) {
                    setActiveEpochIndex(0);
                  }
                  setIsPlaying((prev) => !prev);
                }}
              >
                {isPlaying ? (
                  <>
                    <Pause className="h-3.5 w-3.5" />
                    Pause
                  </>
                ) : (
                  <>
                    <Play className="h-3.5 w-3.5" />
                    Play
                  </>
                )}
              </Button>
            )}

            <Button
              variant="outline"
              size="icon"
              disabled={activeEpochIndex >= maxScrubIndex}
              onClick={() => {
                setIsPlaying(false);
                setActiveEpochIndex((prev) => Math.min(maxScrubIndex, prev + 1));
              }}
              aria-label="Next epoch"
            >
              <ChevronRight className="h-4 w-4" />
            </Button>
          </div>
        </CardHeader>

        <CardContent className="space-y-4">
          {maxScrubIndex > 0 && (
            <div className="flex items-center gap-3">
              <label
                htmlFor="analysis-epoch-scrubber"
                className="text-xs font-medium text-ink-muted shrink-0"
              >
                Epoch Scrubber
              </label>
              <input
                id="analysis-epoch-scrubber"
                type="range"
                min={0}
                max={maxScrubIndex}
                value={activeEpochIndex}
                onChange={(e) => {
                  setIsPlaying(false);
                  setActiveEpochIndex(Number(e.target.value));
                }}
                className="w-full accent-accent cursor-pointer"
              />
            </div>
          )}

          {samples.length > 0 && samples[activeEpochIndex] ? (
            <EEGWaveformChart
              samples={samples[activeEpochIndex]}
              strokeColor={activeStage.color}
            />
          ) : samples.length > 0 ? (
            <div className="rounded-md border border-dashed border-line-strong bg-canvas p-8 text-center text-xs text-ink-muted">
              Waveform playback covers the first {samples.length} epochs (
              {formatEpochTime(samples.length)}). Sleep stages cover the full
              recording.
            </div>
          ) : (
            <div className="rounded-md border border-dashed border-line-strong bg-canvas p-8 text-center text-xs text-ink-muted">
              Waveform sample arrays are held in active memory only. Re-upload{" "}
              <span className="font-mono text-ink-secondary">
                {session.fileName}
              </span>{" "}
              on the Upload EEG page to inspect raw 3000-point waveforms after a
              page reload.
            </div>
          )}
        </CardContent>
      </Card>

      {/* Hypnogram & Stage Distribution */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        <Card className="lg:col-span-7">
          <CardHeader>
            <div>
              <CardTitle>Sleep Hypnogram Timeline</CardTitle>
              <CardDescription className="tabular-nums">
                Epochs {timelinePage * epochWindowSize + 1}–
                {Math.min((timelinePage + 1) * epochWindowSize, totalEpochs)} of{" "}
                {totalEpochs} (click any bar to inspect epoch)
              </CardDescription>
            </div>
            {totalTimelinePages > 1 && (
              <div className="flex items-center gap-2 text-xs">
                <Button
                  variant="outline"
                  size="sm"
                  disabled={timelinePage === 0}
                  onClick={() => setTimelinePage((p) => Math.max(0, p - 1))}
                >
                  Prev
                </Button>
                <span className="font-mono text-ink-muted tabular-nums">
                  {timelinePage + 1} / {totalTimelinePages}
                </span>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={timelinePage >= totalTimelinePages - 1}
                  onClick={() =>
                    setTimelinePage((p) =>
                      Math.min(totalTimelinePages - 1, p + 1)
                    )
                  }
                >
                  Next
                </Button>
              </div>
            )}
          </CardHeader>

          <CardContent>
            <HypnogramChart
              predictions={predictions}
              page={timelinePage}
              pageSize={epochWindowSize}
              activeEpochIndex={activeEpochIndex}
              onSelectEpoch={(idx) => {
                setIsPlaying(false);
                setActiveEpochIndex(idx);
              }}
            />

            <div className="mt-4 flex flex-wrap gap-3 pt-3 border-t border-line">
              {SLEEP_STAGES.map((stage) => (
                <div
                  key={stage.id}
                  className="inline-flex items-center gap-1.5 text-xs text-ink-secondary"
                >
                  <span
                    className="h-2.5 w-2.5 rounded-xs"
                    style={{ backgroundColor: stage.color }}
                  />
                  <span>{stage.label}</span>
                </div>
              ))}
            </div>
          </CardContent>
        </Card>

        <Card className="lg:col-span-5">
          <CardHeader>
            <div>
              <CardTitle>Sleep-Stage Distribution</CardTitle>
              <CardDescription>
                Cumulative duration &amp; proportion across all epochs
              </CardDescription>
            </div>
          </CardHeader>
          <CardContent>
            <StageDistributionChart
              labelFrequency={session.labelFrequency}
              totalMinutes={totalMinutes}
            />
          </CardContent>
        </Card>
      </div>
    </div>
  );
};

export default SleepAnalysisPage;
