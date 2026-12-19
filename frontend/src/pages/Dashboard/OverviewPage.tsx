import { useMemo } from "react";
import { Link } from "react-router-dom";
import { isNetworkError } from "../../api/client";
import {
  Activity,
  ArrowRight,
  Clock,
  FileText,
  FolderKanban,
  Star,
  Upload,
} from "lucide-react";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "../../components/ui/Card";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import {
  ServerWakingBanner,
  type ServerState,
} from "../../components/ui/ServerWakingBanner";
import { Skeleton } from "../../components/ui/Skeleton";
import { KpiCard } from "../../components/dashboard/KpiCard";
import { SleepTrendChart } from "../../components/charts/SleepTrendChart";
import { StageDonut } from "../../components/charts/StageDonut";
import { useAnalysisSession } from "../../hooks/useAnalysisSession";
import { useUserRecordings } from "../../hooks/useUserRecordings";
import { formatDayMonth, formatRelative } from "../../utils/date";
import {
  epochsToMinutes,
  extractFileName,
  parseSleepRating,
} from "../../utils/sleepStages";

const OverviewPage = () => {
  const { profile, recordings, isLoading, error, refetch } = useUserRecordings();
  const { session } = useAnalysisSession();

  const stats = useMemo(() => {
    const ratings = recordings
      .map((rec) => parseSleepRating(rec.sleepRating))
      .filter((val): val is number => val !== null);

    const avgRating =
      ratings.length > 0
        ? ratings.reduce((acc, val) => acc + val, 0) / ratings.length
        : null;

    const reportsCount = recordings.filter(
      (rec) => Boolean(rec.report && rec.report.trim().length > 0)
    ).length;

    // Total duration from stored predictions when present, or active analysis session
    const storedEpochs = recordings.reduce(
      (acc, rec) => acc + (rec.predictions?.length ?? 0),
      0
    );
    const activeEpochs = session?.predictions.length ?? 0;
    const totalEpochs = storedEpochs > 0 ? storedEpochs : activeEpochs;
    const totalMinutes = epochsToMinutes(totalEpochs);

    return {
      totalRecordings: recordings.length,
      avgRating,
      reportsCount,
      totalEpochs,
      totalMinutes,
      durationSource:
        storedEpochs > 0
          ? "Across saved epoch records"
          : activeEpochs > 0
          ? `Active session (${session?.fileName})`
          : "Run an analysis to measure duration",
    };
  }, [recordings, session]);

  const recentRecordings = useMemo(() => recordings.slice(0, 5), [recordings]);
  const recentReports = useMemo(
    () =>
      recordings
        .filter((rec) => Boolean(rec.report && rec.report.trim()))
        .slice(0, 4),
    [recordings]
  );

  return (
    <div className="space-y-6">
      {/* Welcome Header */}
      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4 rounded-lg border border-line bg-surface p-5 sm:p-6">
        <div className="space-y-1">
          <p className="text-xs font-medium uppercase tracking-wider text-accent">
            SleepSense Analytics Overview
          </p>
          <h2 className="text-xl sm:text-2xl font-semibold tracking-tight text-ink">
            Welcome back{profile?.name ? `, ${profile.name}` : ""}
          </h2>
          <p className="text-xs sm:text-sm text-ink-muted">
            Monitor polysomnography EEG uploads, staging telemetry, and AI
            clinical sleep reports.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5 shrink-0">
          {session && (
            <Link to="/analysis">
              <Button variant="outline" size="md">
                <Activity className="h-4 w-4" />
                Active Analysis
              </Button>
            </Link>
          )}
          <Link to="/upload">
            <Button size="md">
              <Upload className="h-4 w-4" />
              Upload EEG Recording
            </Button>
          </Link>
        </div>
      </div>

      {error && (
        <ServerWakingBanner
          state={(isNetworkError(error) ? "waking" : "error") as ServerState}
          message={
            isNetworkError(error)
              ? "Your recordings are safe. The free-tier API is booting and will answer shortly."
              : "The backend returned an error while loading your recordings."
          }
          onRetry={() => refetch()}
        />
      )}

      {/* KPI Cards */}
      {isLoading ? (
        <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
          {[1, 2, 3, 4].map((n) => (
            <Card key={n}>
              <CardContent className="p-5 space-y-3">
                <Skeleton className="h-4 w-28" />
                <Skeleton className="h-8 w-20" />
                <Skeleton className="h-3 w-36" />
              </CardContent>
            </Card>
          ))}
        </div>
      ) : (
        <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
          <KpiCard
            label="Total EEG Recordings"
            value={String(stats.totalRecordings)}
            helper={
              stats.totalRecordings > 0
                ? `Latest: ${extractFileName(recordings[0]?.path)}`
                : "No recordings uploaded yet"
            }
            icon={<FolderKanban className="h-4 w-4" />}
          />
          <KpiCard
            label="Average Sleep Rating"
            value={
              stats.avgRating !== null ? `${stats.avgRating.toFixed(2)} / 5` : "—"
            }
            helper="Mean stage-depth score across recordings"
            icon={<Star className="h-4 w-4" />}
          />
          <KpiCard
            label="Analyzed Sleep Duration"
            value={
              stats.totalEpochs > 0 ? `${stats.totalMinutes.toFixed(1)} min` : "—"
            }
            helper={stats.durationSource}
            icon={<Clock className="h-4 w-4" />}
          />
          <KpiCard
            label="AI Sleep Reports"
            value={String(stats.reportsCount)}
            helper="Generated via Gemini 2.5 Flash"
            icon={<FileText className="h-4 w-4" />}
          />
        </div>
      )}

      {/* Charts Row */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        <Card className="lg:col-span-7">
          <CardHeader>
            <div>
              <CardTitle>Sleep Rating Trend</CardTitle>
              <CardDescription>
                Chronological sleep rating across your saved EEG recordings
              </CardDescription>
            </div>
            <Link
              to="/recordings"
              className="text-xs font-medium text-accent hover:text-accent-hover inline-flex items-center gap-1"
            >
              All recordings <ArrowRight className="h-3 w-3" />
            </Link>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <Skeleton className="h-56 w-full" />
            ) : (
              <SleepTrendChart recordings={recordings} />
            )}
          </CardContent>
        </Card>

        <Card className="lg:col-span-5">
          <CardHeader>
            <div>
              <CardTitle>Sleep-Stage Distribution</CardTitle>
              <CardDescription>
                {session
                  ? `Active session: ${session.fileName}`
                  : "Stage breakdown from latest analyzed session"}
              </CardDescription>
            </div>
            {session && (
              <Link
                to="/analysis"
                className="text-xs font-medium text-accent hover:text-accent-hover inline-flex items-center gap-1"
              >
                Inspect <ArrowRight className="h-3 w-3" />
              </Link>
            )}
          </CardHeader>
          <CardContent>
            {session ? (
              <StageDonut
                frequency={session.labelFrequency}
                unitLabel="Min"
                formatValue={(value) => value.toFixed(1)}
              />
            ) : (
              <div className="py-8 text-center">
                <p className="text-xs text-ink-muted max-w-xs mx-auto">
                  Upload or analyze an EEG `.pt` recording in this session to
                  view Wake, N1, N2, N3, and REM stage distribution.
                </p>
                <Link to="/upload" className="inline-block mt-4">
                  <Button size="sm" variant="outline">
                    Go to Upload EEG
                  </Button>
                </Link>
              </div>
            )}
          </CardContent>
        </Card>
      </div>

      {/* Recent Analyses & Recent AI Reports */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        <Card className="lg:col-span-7">
          <CardHeader>
            <div>
              <CardTitle>Recent EEG Analyses</CardTitle>
              <CardDescription>
                Latest recordings persisted in your workspace
              </CardDescription>
            </div>
            <Link
              to="/recordings"
              className="text-xs font-medium text-accent hover:text-accent-hover inline-flex items-center gap-1"
            >
              Manage <ArrowRight className="h-3 w-3" />
            </Link>
          </CardHeader>
          <CardContent className="p-0">
            {isLoading ? (
              <div className="p-5 space-y-3">
                {[1, 2, 3].map((n) => (
                  <Skeleton key={n} className="h-10 w-full" />
                ))}
              </div>
            ) : recentRecordings.length === 0 ? (
              <div className="p-6">
                <EmptyState
                  icon={<FolderKanban className="h-5 w-5" />}
                  title="No EEG recordings yet"
                  description="Upload a .pt EEG recording to classify sleep stages and persist results."
                  action={
                    <Link to="/upload">
                      <Button size="sm">Upload Recording</Button>
                    </Link>
                  }
                />
              </div>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-left text-xs">
                  <caption className="sr-only">
                    Five most recent EEG analyses with upload time, sleep rating
                    and completion status.
                  </caption>
                  <thead className="border-b border-line bg-subtle text-ink-muted">
                    <tr>
                      <th scope="col" className="px-5 py-2.5 font-medium">Recording</th>
                      <th scope="col" className="px-5 py-2.5 font-medium">Uploaded</th>
                      <th scope="col" className="px-5 py-2.5 font-medium">Sleep Rating</th>
                      <th scope="col" className="px-5 py-2.5 font-medium text-right">
                        Status
                      </th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-line">
                    {recentRecordings.map((rec) => {
                      const rating = parseSleepRating(rec.sleepRating);
                      return (
                        <tr
                          key={rec._id}
                          className="hover:bg-subtle/50 transition-colors"
                        >
                          <td className="px-5 py-3 font-medium text-ink max-w-[180px] truncate">
                            {extractFileName(rec.path)}
                          </td>
                          <td className="px-5 py-3 text-ink-muted whitespace-nowrap">
                            {formatRelative(rec.createdAt)}
                          </td>
                          <td className="px-5 py-3 font-mono tabular-nums text-ink-secondary">
                            {rating !== null ? `${rating.toFixed(2)} / 5` : "N/A"}
                          </td>
                          <td className="px-5 py-3 text-right">
                            <Badge variant="success">Completed</Badge>
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            )}
          </CardContent>
        </Card>

        <Card className="lg:col-span-5">
          <CardHeader>
            <div>
              <CardTitle>Recent AI Reports</CardTitle>
              <CardDescription>
                Plain-text clinical sleep summaries
              </CardDescription>
            </div>
            <Link
              to="/reports"
              className="text-xs font-medium text-accent hover:text-accent-hover inline-flex items-center gap-1"
            >
              View all <ArrowRight className="h-3 w-3" />
            </Link>
          </CardHeader>
          <CardContent className="space-y-3">
            {isLoading ? (
              <div className="space-y-3">
                {[1, 2, 3].map((n) => (
                  <Skeleton key={n} className="h-16 w-full" />
                ))}
              </div>
            ) : recentReports.length === 0 ? (
              <p className="py-8 text-center text-xs text-ink-muted">
                No AI sleep reports have been generated yet.
              </p>
            ) : (
              recentReports.map((rec) => (
                <Link
                  key={rec._id}
                  to={`/reports?id=${encodeURIComponent(rec._id)}`}
                  className="block rounded-md border border-line bg-canvas p-3.5 hover:border-accent/40 transition-colors"
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-xs font-semibold text-ink truncate">
                      {extractFileName(rec.path)}
                    </span>
                    <span className="text-[11px] text-ink-muted shrink-0">
                      {formatDayMonth(rec.createdAt)}
                    </span>
                  </div>
                  <p className="mt-1.5 text-xs text-ink-muted line-clamp-2 leading-relaxed">
                    {rec.report}
                  </p>
                </Link>
              ))
            )}
          </CardContent>
        </Card>
      </div>
    </div>
  );
};

export default OverviewPage;
