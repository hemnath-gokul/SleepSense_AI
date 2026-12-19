import { backendClient } from "./client";
import type {
  CreateFilePayload,
  CreateFileResponse,
  DeleteFilePayload,
  UnfinishedDeletion,
  UploadFileResponse,
} from "../types";

export const uploadRawEegFile = async (
  file: File,
  onProgress?: (percent: number) => void
): Promise<UploadFileResponse> => {
  const formData = new FormData();
  formData.append("file", file);

  const { data } = await backendClient.post<UploadFileResponse>("/upload", formData, {
    onUploadProgress: (event) => {
      if (onProgress && event.total) {
        onProgress(Math.round((event.loaded * 100) / event.total));
      }
    },
  });
  return data;
};

/** Fetched with the bearer token; recordings have no public URL. */
export const fetchRecordingFile = async (id: string): Promise<Blob> => {
  const { data } = await backendClient.get<Blob>(
    `/api/v1/recordings/${encodeURIComponent(id)}/file`,
    { responseType: "blob", timeout: 300000 }
  );
  return data;
};

export const createRecordingFile = async (
  payload: CreateFilePayload
): Promise<CreateFileResponse> => {
  const { data } = await backendClient.post<CreateFileResponse>(
    "/files/create",
    payload
  );
  return data;
};

export const fetchUnfinishedDeletions = async (): Promise<
  UnfinishedDeletion[]
> => {
  const { data } = await backendClient.get<UnfinishedDeletion[]>(
    "/api/v1/recordings/unfinished-deletions"
  );
  return data;
};

export const deleteRecordingFile = async (
  payload: DeleteFilePayload
): Promise<{ message: string }> => {
  const { data } = await backendClient.post<{ message: string }>(
    "/files/delete",
    payload
  );
  return data;
};
