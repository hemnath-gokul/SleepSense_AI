import { useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { formatFullDate, formatRelative, formatTime } from "../../utils/date";
import { isAxiosError } from "axios";
import {
  Download,
  FileText,
  FolderKanban,
  Search,
  Star,
  Trash2,
  Upload,
} from "lucide-react";
import { isNetworkError } from "../../api/client";
import { fetchRecordingFile } from "../../api/files";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { Card, CardContent } from "../../components/ui/Card";
import { EmptyState } from "../../components/ui/EmptyState";
import {
  ServerWakingBanner,
  type ServerState,
} from "../../components/ui/ServerWakingBanner";
import { Input } from "../../components/ui/Input";
import { Skeleton } from "../../components/ui/Skeleton";
import { usePreferences } from "../../hooks/usePreferences";
import { useToast } from "../../hooks/useToast";
import {
  useDeleteRecording,
  useUserRecordings,
} from "../../hooks/useUserRecordings";
import { downloadErrorMessage, saveBlob } from "../../utils/download";
import { extractFileName, parseSleepRating } from "../../utils/sleepStages";
import { cn } from "../../utils/cn";

const PAGE_SIZE = 10;

type RatingFilter = "all" | "high" | "low";

const RecordingsPage = () => {
  const { recordings, isLoading, error, refetch } = useUserRecordings();
  const deleteMutation = useDeleteRecording();
  const { preferences } = usePreferences();
  const { toast } = useToast();

  const [searchQuery, setSearchQuery] = useState("");
  const [ratingFilter, setRatingFilter] = useState<RatingFilter>("all");
  const [page, setPage] = useState(1);
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);
  const [downloadingId, setDownloadingId] = useState<string | null>(null);

  const filteredRecordings = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    return recordings.filter((rec) => {
      const rating = parseSleepRating(rec.sleepRating);
      if (ratingFilter === "high" && (rating === null || rating < 3)) {
        return false;
      }
      if (ratingFilter === "low" && (rating === null || rating >= 3)) {
        return false;
      }
      if (!q) return true;
      return (
        extractFileName(rec.path).toLowerCase().includes(q) ||
        (rec.report || "").toLowerCase().includes(q)
      );
    });
  }, [recordings, searchQuery, ratingFilter]);

  const totalPages = Math.max(
    1,
    Math.ceil(filteredRecordings.length / PAGE_SIZE)
  );
  const safePage = Math.min(page, totalPages);
  const paginatedRecordings = useMemo(() => {
    const start = (safePage - 1) * PAGE_SIZE;
    return filteredRecordings.slice(start, start + PAGE_SIZE);
  }, [filteredRecordings, safePage]);

  const handleDelete = async (fileId: string, fileName: string) => {
    try {
      await deleteMutation.mutateAsync(fileId);
      setConfirmDeleteId(null);
      toast({
        variant: "success",
        title: "Recording deleted",
        description: `${fileName} was removed from your workspace.`,
      });
    } catch (err) {
      const started = isAxiosError(err) && err.response?.status === 503;
      toast({
        variant: "error",
        title: started ? "Deletion not finished" : "Delete failed",
        description: started
          ? "The recording is hidden, but some of its data is not deleted yet."
          : "Could not delete the selected recording.",
      });
    }
  };

  const handleDownload = async (fileId: string, fileName: string) => {
    setDownloadingId(fileId);
    try {
      saveBlob(await fetchRecordingFile(fileId), fileName);
    } catch (err) {
      toast({
        variant: "error",
        title: "Download failed",
        description: downloadErrorMessage(
          isAxiosError(err) ? err.response?.status : 0
        ),
      });
    } finally {
      setDownloadingId(null);
    }
  };

  const cellPad = preferences.compactTables ? "py-2.5 px-4" : "py-3.5 px-5";

  return (
    <div className="space-y-5">
      {/* Controls Bar */}
      <Card>
        <CardContent className="p-4 flex flex-col md:flex-row md:items-center md:justify-between gap-3">
          <div className="flex flex-col sm:flex-row items-stretch sm:items-center gap-3 flex-1">
            <div className="relative flex-1 max-w-md">
              <Search
                className="absolute left-3 top-1/2 -translate-y-1/2 h-3.5 w-3.5 text-ink-muted"
                aria-hidden="true"
              />
              <Input
                type="search"
                value={searchQuery}
                onChange={(e) => {
                  setSearchQuery(e.target.value);
                  setPage(1);
                }}
                placeholder="Search by filename or report text..."
                aria-label="Search recordings"
                className="pl-9"
              />
            </div>

            <select
              aria-label="Filter by sleep rating"
              value={ratingFilter}
              onChange={(e) => {
                setRatingFilter(e.target.value as RatingFilter);
                setPage(1);
              }}
              className="h-9 rounded-md border border-line-strong bg-canvas px-3 text-xs text-ink focus:border-accent focus:outline-none"
            >
              <option value="all">All ratings</option>
              <option value="high">Sleep rating ≥ 3.0</option>
              <option value="low">Sleep rating &lt; 3.0</option>
            </select>
          </div>

          <Link to="/upload">
            <Button size="md">
              <Upload className="h-4 w-4" />
              Upload EEG
            </Button>
          </Link>
        </CardContent>
      </Card>

      {error && (
        <ServerWakingBanner
          state={(isNetworkError(error) ? "waking" : "error") as ServerState}
          message={
            isNetworkError(error)
              ? "The recordings API is waking from idle. Your data is untouched."
              : "The backend returned an error while loading recordings."
          }
          onRetry={() => refetch()}
        />
      )}

      {isLoading ? (
        <Card>
          <CardContent className="p-5 space-y-3">
            {[1, 2, 3, 4, 5].map((n) => (
              <Skeleton key={n} className="h-12 w-full" />
            ))}
          </CardContent>
        </Card>
      ) : filteredRecordings.length === 0 ? (
        <EmptyState
          icon={<FolderKanban className="h-5 w-5" />}
          title={
            recordings.length === 0
              ? "No EEG recordings yet"
              : "No recordings match your filters"
          }
          description={
            recordings.length === 0
              ? "Upload a .pt EEG recording to classify sleep stages and save it here."
              : "Adjust your search query or rating filter to see saved recordings."
          }
          action={
            recordings.length === 0 ? (
              <Link to="/upload">
                <Button>Upload First Recording</Button>
              </Link>
            ) : (
              <Button
                variant="outline"
                size="sm"
                onClick={() => {
                  setSearchQuery("");
                  setRatingFilter("all");
                }}
              >
                Clear Filters
              </Button>
            )
          }
        />
      ) : (
        <Card>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <caption className="sr-only">
                Saved EEG recordings with date, analysis status, sleep rating
                and row actions.
              </caption>
              <thead className="border-b border-line bg-subtle text-ink-muted">
                <tr>
                  <th scope="col" className="px-5 py-3 font-medium">File Information</th>
                  <th scope="col" className="px-5 py-3 font-medium">Recording Date</th>
                  <th scope="col" className="px-5 py-3 font-medium">Analysis Status</th>
                  <th scope="col" className="px-5 py-3 font-medium">Sleep Rating</th>
                  <th scope="col" className="px-5 py-3 font-medium text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-line">
                {paginatedRecordings.map((rec) => {
                  const fileName = extractFileName(rec.path);
                  const rating = parseSleepRating(rec.sleepRating);
                  const isConfirming = confirmDeleteId === rec._id;

                  return (
                    <tr
                      key={rec._id}
                      className="hover:bg-subtle/40 transition-colors"
                    >
                      <td className={cn(cellPad, "max-w-[240px]")}>
                        <p className="font-medium text-ink truncate">
                          {fileName}
                        </p>
                        <p className="text-[11px] text-ink-muted truncate">
                          {rec.path}
                        </p>
                      </td>
                      <td className={cn(cellPad, "whitespace-nowrap")}>
                        <p className="text-ink">
                          {formatFullDate(rec.createdAt)}
                        </p>
                        <p className="text-[11px] text-ink-muted">
                          {formatTime(rec.createdAt)} (
                          {formatRelative(rec.createdAt)})
                        </p>
                      </td>
                      <td className={cellPad}>
                        <Badge variant={rec.report ? "success" : "neutral"}>
                          {rec.report ? "Analyzed" : "Stored"}
                        </Badge>
                      </td>
                      <td className={cn(cellPad, "font-mono tabular-nums")}>
                        {rating !== null ? (
                          <span className="inline-flex items-center gap-1 font-semibold text-ink">
                            <Star className="h-3.5 w-3.5 text-warning" />
                            {rating.toFixed(2)}
                          </span>
                        ) : (
                          <span className="text-ink-muted">N/A</span>
                        )}
                      </td>
                      <td className={cn(cellPad, "text-right")}>
                        {isConfirming ? (
                          <div className="inline-flex items-center gap-2">
                            <Button
                              variant="outline"
                              size="sm"
                              onClick={() => setConfirmDeleteId(null)}
                            >
                              Cancel
                            </Button>
                            <Button
                              variant="danger"
                              size="sm"
                              disabled={deleteMutation.isPending}
                              onClick={() => handleDelete(rec._id, fileName)}
                            >
                              {deleteMutation.isPending
                                ? "Deleting..."
                                : "Confirm"}
                            </Button>
                          </div>
                        ) : (
                          <div className="inline-flex items-center gap-1.5">
                            <Link
                              to={`/reports?id=${encodeURIComponent(rec._id)}`}
                            >
                              <Button variant="outline" size="sm">
                                <FileText className="h-3.5 w-3.5" />
                                View Report
                              </Button>
                            </Link>
                            <Button
                              variant="ghost"
                              size="icon"
                              disabled={downloadingId !== null}
                              onClick={() => handleDownload(rec._id, fileName)}
                              aria-label={`Download ${fileName}`}
                              title="Download recording"
                            >
                              <Download className="h-3.5 w-3.5" />
                            </Button>
                            <Button
                              variant="ghost"
                              size="icon"
                              onClick={() => setConfirmDeleteId(rec._id)}
                              aria-label={`Delete ${fileName}`}
                              className="hover:text-danger"
                            >
                              <Trash2 className="h-3.5 w-3.5" />
                            </Button>
                          </div>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          {/* Pagination Footer */}
          <div className="flex flex-wrap items-center justify-between gap-3 border-t border-line px-5 py-3 text-xs text-ink-muted">
            <span className="tabular-nums">
              Showing {(safePage - 1) * PAGE_SIZE + 1}–
              {Math.min(safePage * PAGE_SIZE, filteredRecordings.length)} of{" "}
              {filteredRecordings.length} recordings
            </span>
            {totalPages > 1 && (
              <div className="flex items-center gap-2">
                <Button
                  variant="outline"
                  size="sm"
                  disabled={safePage <= 1}
                  onClick={() => setPage((p) => Math.max(1, p - 1))}
                >
                  Previous
                </Button>
                <span className="font-mono tabular-nums">
                  {safePage} / {totalPages}
                </span>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={safePage >= totalPages}
                  onClick={() => setPage((p) => Math.min(totalPages, p + 1))}
                >
                  Next
                </Button>
              </div>
            )}
          </div>
        </Card>
      )}
    </div>
  );
};

export default RecordingsPage;
