import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getUserProfile } from "../api/auth";
import { deleteRecordingFile, fetchUnfinishedDeletions } from "../api/files";
import { getStoredUser } from "../utils/auth";
import { reportForDisplay } from "../utils/reportSafety";
import type { RecordingFile } from "../types";

export const userRecordingsQueryKey = (userId?: string) =>
  ["user-recordings", userId] as const;

const unfinishedDeletionsQueryKey = (userId?: string) =>
  ["unfinished-deletions", userId] as const;

export const useUnfinishedDeletions = () => {
  const userId = getStoredUser()?._id;
  return useQuery({
    queryKey: unfinishedDeletionsQueryKey(userId),
    queryFn: fetchUnfinishedDeletions,
    enabled: Boolean(userId),
  });
};

export const useUserRecordings = () => {
  const user = getStoredUser();
  const userId = user?._id;

  const query = useQuery({
    queryKey: userRecordingsQueryKey(userId),
    queryFn: async () => {
      if (!userId) return { user: null, files: [] as RecordingFile[] };
      const res = await getUserProfile(userId);
      const files = (res.user?.files ?? [])
        .map((file) => ({ ...file, report: reportForDisplay(file.report) }))
        .sort(
          (a, b) =>
            new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime()
        );
      return { user: res.user, files };
    },
    enabled: Boolean(userId),
    staleTime: 30_000,
  });

  return {
    userId,
    storedUser: user,
    profile: query.data?.user ?? user,
    recordings: query.data?.files ?? [],
    isLoading: query.isLoading,
    isFetching: query.isFetching,
    error: query.error,
    refetch: query.refetch,
  };
};

export const useDeleteRecording = () => {
  const queryClient = useQueryClient();
  const user = getStoredUser();

  return useMutation({
    mutationFn: async (fileId: string) => {
      if (!user?._id) throw new Error("Not authenticated");
      return deleteRecordingFile({ userId: user._id, fileId });
    },
    // Also after a failure: a deletion that started hides the recording at once.
    onSettled: () => {
      queryClient.invalidateQueries({
        queryKey: userRecordingsQueryKey(user?._id),
      });
      queryClient.invalidateQueries({
        queryKey: unfinishedDeletionsQueryKey(user?._id),
      });
    },
  });
};
