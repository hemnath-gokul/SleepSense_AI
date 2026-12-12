import { mlClient } from "./client";
import type { GenerateReportResponse, PredictResponse } from "../types";

export const predictFromUpload = async (
  file: File,
  page = 1,
  pageSize = 2000,
  onProgress?: (percent: number) => void
): Promise<PredictResponse> => {
  const formData = new FormData();
  formData.append("file", file);

  const { data } = await mlClient.post<PredictResponse>("/predict-upload", formData, {
    params: { page, page_size: pageSize },
    onUploadProgress: (event) => {
      if (onProgress && event.total) {
        onProgress(Math.round((event.loaded * 100) / event.total));
      }
    },
  });
  return data;
};

export const predictFromPath = async (
  filePath: string,
  page = 1,
  pageSize = 5000
): Promise<PredictResponse> => {
  const { data } = await mlClient.post<PredictResponse>(
    "/predict",
    { file_path: filePath },
    { params: { page, page_size: pageSize } }
  );
  return data;
};

export const generateSleepReport = async (
  predictions: number[]
): Promise<GenerateReportResponse> => {
  const { data } = await mlClient.post<GenerateReportResponse>(
    "/generate_sleep_report",
    { predictions }
  );
  return data;
};
