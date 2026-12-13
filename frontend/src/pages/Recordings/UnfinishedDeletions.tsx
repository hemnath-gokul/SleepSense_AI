import { isAxiosError } from "axios";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { Card, CardContent } from "../../components/ui/Card";
import { useToast } from "../../hooks/useToast";
import {
  useDeleteRecording,
  useUnfinishedDeletions,
} from "../../hooks/useUserRecordings";
import { formatFullDate, formatTime } from "../../utils/date";
import { deletionFailure } from "../../utils/deletion";

/** Recordings that are hidden but not fully deleted, each with a retry. */
export const UnfinishedDeletions = () => {
  const { data: deletions = [], isError, refetch } = useUnfinishedDeletions();
  const deleteMutation = useDeleteRecording();
  const { toast } = useToast();
  const [retryingId, setRetryingId] = useState<string | null>(null);

  const retry = async (id: string) => {
    setRetryingId(id);
    try {
      await deleteMutation.mutateAsync(id);
      toast({ variant: "success", title: "Deletion finished" });
    } catch (err) {
      const status = isAxiosError(err) ? err.response?.status : 0;
      if (status === 404) {
        // Another request finished it first.
        toast({ variant: "success", title: "Deletion finished" });
      } else {
        toast({ variant: "error", ...deletionFailure(status) });
      }
    } finally {
      setRetryingId(null);
    }
  };

  if (isError) {
    return (
      <Card>
        <CardContent className="p-4 flex flex-wrap items-center justify-between gap-3 text-xs">
          <p role="alert" className="text-ink-muted">
            Could not check for unfinished deletions.
          </p>
          <Button variant="outline" size="sm" onClick={() => refetch()}>
            Check again
          </Button>
        </CardContent>
      </Card>
    );
  }
  if (deletions.length === 0) return null;

  return (
    <Card>
      <CardContent className="p-4 space-y-3">
        <div>
          <h2 className="text-sm font-semibold text-ink">
            Unfinished deletions
          </h2>
          <p className="mt-0.5 text-xs text-ink-muted">
            These recordings are hidden, but some of their data is not deleted
            yet.
          </p>
        </div>
        <ul className="divide-y divide-line text-xs">
          {deletions.map((deletion) => {
            const recorded = `${formatFullDate(deletion.createdAt)}, ${formatTime(deletion.createdAt)}`;
            return (
              <li
                key={deletion.id}
                className="flex flex-wrap items-center justify-between gap-3 py-2"
              >
                <div>
                  <p className="text-ink">Recording from {recorded}</p>
                  <p className="text-[11px] text-ink-muted">
                    Deletion started{" "}
                    {formatFullDate(deletion.deletionRequestedAt)},{" "}
                    {formatTime(deletion.deletionRequestedAt)}
                  </p>
                </div>
                <Button
                  variant="outline"
                  size="sm"
                  disabled={retryingId !== null}
                  onClick={() => retry(deletion.id)}
                  aria-label={`Retry deleting the recording from ${recorded}`}
                >
                  {retryingId === deletion.id ? "Deleting..." : "Retry"}
                </Button>
              </li>
            );
          })}
        </ul>
      </CardContent>
    </Card>
  );
};
