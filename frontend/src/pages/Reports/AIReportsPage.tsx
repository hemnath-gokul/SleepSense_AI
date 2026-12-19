import { useEffect, useMemo, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { formatDateTime, formatDayMonth } from "../../utils/date";
import { FileText, Search, Star, Upload } from "lucide-react";
import { ReportDetailPanel } from "../../components/reports/ReportDetailPanel";
import { Button } from "../../components/ui/Button";
import { Card, CardContent } from "../../components/ui/Card";
import { EmptyState } from "../../components/ui/EmptyState";
import { Input } from "../../components/ui/Input";
import { Skeleton } from "../../components/ui/Skeleton";
import { useAnalysisSession } from "../../hooks/useAnalysisSession";
import { useUserRecordings } from "../../hooks/useUserRecordings";
import { extractFileName, parseSleepRating } from "../../utils/sleepStages";
import { cn } from "../../utils/cn";

const AIReportsPage = () => {
  const [searchParams, setSearchParams] = useSearchParams();
  const { recordings, isLoading } = useUserRecordings();
  const { session } = useAnalysisSession();

  const [searchQuery, setSearchQuery] = useState("");
  const [selectedRecordingFilter, setSelectedRecordingFilter] = useState("all");

  const reports = useMemo(
    () =>
      recordings.filter((rec) => Boolean(rec.report && rec.report.trim() !== "")),
    [recordings]
  );

  const filteredReports = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    return reports.filter((rec) => {
      if (
        selectedRecordingFilter !== "all" &&
        rec._id !== selectedRecordingFilter
      ) {
        return false;
      }
      if (!q) return true;
      return (
        extractFileName(rec.path).toLowerCase().includes(q) ||
        (rec.report || "").toLowerCase().includes(q)
      );
    });
  }, [reports, searchQuery, selectedRecordingFilter]);

  const requestedId = searchParams.get("id");
  const activeReport = useMemo(() => {
    if (filteredReports.length === 0) return null;
    if (requestedId) {
      const match = filteredReports.find((r) => r._id === requestedId);
      if (match) return match;
    }
    return filteredReports[0];
  }, [filteredReports, requestedId]);

  useEffect(() => {
    if (activeReport && activeReport._id !== requestedId) {
      setSearchParams({ id: activeReport._id }, { replace: true });
    }
  }, [activeReport, requestedId, setSearchParams]);

  if (isLoading) {
    return (
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        <div className="lg:col-span-4 space-y-3">
          {[1, 2, 3, 4].map((n) => (
            <Skeleton key={n} className="h-20 w-full" />
          ))}
        </div>
        <div className="lg:col-span-8">
          <Skeleton className="h-96 w-full" />
        </div>
      </div>
    );
  }

  if (reports.length === 0) {
    return (
      <EmptyState
        icon={<FileText className="h-5 w-5" />}
        title="No AI sleep reports available"
        description="Upload and analyze an EEG .pt recording to generate a Gemini sleep report."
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

  return (
    <div className="space-y-5">
      {/* Filter Bar */}
      <Card className="no-print">
        <CardContent className="p-4 flex flex-col sm:flex-row items-stretch sm:items-center gap-3">
          <div className="relative flex-1">
            <Search
              className="absolute left-3 top-1/2 -translate-y-1/2 h-3.5 w-3.5 text-ink-muted"
              aria-hidden="true"
            />
            <Input
              type="search"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search reports by filename or text..."
              aria-label="Search AI sleep reports"
              className="pl-9"
            />
          </div>

          <select
            aria-label="Filter by recording"
            value={selectedRecordingFilter}
            onChange={(e) => setSelectedRecordingFilter(e.target.value)}
            className="h-9 rounded-md border border-line-strong bg-canvas px-3 text-xs text-ink focus:border-accent focus:outline-none"
          >
            <option value="all">All recordings ({reports.length})</option>
            {reports.map((rec) => (
              <option key={rec._id} value={rec._id}>
                {extractFileName(rec.path)} (
                {formatDayMonth(rec.createdAt)})
              </option>
            ))}
          </select>
        </CardContent>
      </Card>

      {filteredReports.length === 0 ? (
        <EmptyState
          icon={<FileText className="h-5 w-5" />}
          title="No reports match your filter"
          description="Clear the search input or select All recordings to inspect your saved reports."
          action={
            <Button
              variant="outline"
              size="sm"
              onClick={() => {
                setSearchQuery("");
                setSelectedRecordingFilter("all");
              }}
            >
              Reset Filters
            </Button>
          }
        />
      ) : (
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
          {/* Report History List */}
          <div className="lg:col-span-4 space-y-2.5 no-print">
            {filteredReports.map((rec) => {
              const isSelected = activeReport?._id === rec._id;
              const rating = parseSleepRating(rec.sleepRating);
              return (
                <button
                  key={rec._id}
                  type="button"
                  onClick={() => setSearchParams({ id: rec._id })}
                  aria-pressed={isSelected}
                  className={cn(
                    "w-full text-left rounded-lg border p-3.5 transition-colors cursor-pointer",
                    isSelected
                      ? "border-accent bg-accent-soft"
                      : "border-line bg-surface hover:border-line-strong"
                  )}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-xs font-semibold text-ink truncate">
                      {extractFileName(rec.path)}
                    </span>
                    {rating !== null && (
                      <span className="inline-flex items-center gap-1 text-[11px] font-mono text-ink-secondary shrink-0">
                        <Star className="h-3 w-3 text-warning" />
                        {rating.toFixed(2)}
                      </span>
                    )}
                  </div>
                  <p className="mt-1 text-[11px] text-ink-muted">
                    {formatDateTime(rec.createdAt)}
                  </p>
                  <p className="mt-1.5 text-xs text-ink-secondary line-clamp-2">
                    {rec.report}
                  </p>
                </button>
              );
            })}
          </div>

          {/* Selected Report Detail */}
          <div className="lg:col-span-8">
            {activeReport && (
              <ReportDetailPanel
                recording={activeReport}
                matchingSession={
                  session?.recordingId === activeReport._id ? session : null
                }
              />
            )}
          </div>
        </div>
      )}
    </div>
  );
};

export default AIReportsPage;
