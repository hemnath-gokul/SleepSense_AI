export type SleepStageId = 0 | 1 | 2 | 3 | 4;

export type SleepStageKey = "Wake" | "N1" | "N2" | "N3" | "REM";

export interface SleepStageMeta {
  id: SleepStageId;
  key: SleepStageKey;
  label: string;
  shortLabel: string;
  description: string;
  color: string;
  lightBadgeClass: string;
  darkBadgeClass: string;
}

export interface RecordingFile {
  _id: string;
  path: string;
  report?: string;
  predictions?: number[];
  sleepRating?: string;
  createdAt: string;
  updatedAt: string;
}

export interface UserProfile {
  _id: string;
  name: string;
  email: string;
  files?: RecordingFile[];
}

export interface AuthResponse {
  message: string;
  user: UserProfile;
}

export interface GetUserResponse {
  user: UserProfile;
}

export interface TokenResponse {
  token: string;
  tokenType: string;
  expiresIn: number;
  user: Pick<UserProfile, "_id" | "name" | "email">;
}

export interface UploadFileResponse {
  /** Passed back to /files/create; not a URL. */
  storageKey: string;
}

export interface LabeledPrediction {
  Label: SleepStageKey;
}

export interface PredictResponse {
  predictions: number[];
  labeled_preds: LabeledPrediction[];
  label_frequency: Partial<Record<SleepStageKey, number>>;
  page: number;
  page_size: number;
  total_trials: number;
  samples: number[][];
  // Additive fields; older servers may omit them.
  model_version?: string;
  inference_backend?: string;
  temperature?: number;
  smoothed?: boolean;
  prediction_mode?: "raw" | "smoothed";
  raw_predictions?: number[];
  confidence?: number[];
  probabilities?: number[][];
  class_labels?: string[];
  /** Stages for the whole recording, regardless of the requested page. */
  all_predictions?: number[];
  total_label_frequency?: Partial<Record<SleepStageKey, number>>;
}

export interface GenerateReportResponse {
  sleep_report: string;
  source?: string;
  report_model?: string;
}

export interface CreateFilePayload {
  userId: string;
  path: string;
  report: string;
  sleepRating?: string;
  predictions?: number[];
}

export interface CreateFileResponse {
  message: string;
  file: RecordingFile;
}

export interface DeleteFilePayload {
  userId: string;
  fileId: string;
}

/** A hidden recording that still has data to remove. */
export interface UnfinishedDeletion {
  id: string;
  createdAt: string;
  deletionRequestedAt: string;
}

export interface AnalysisSession {
  recordingId?: string;
  fileName: string;
  filePath?: string;
  fileSizeBytes?: number;
  analyzedAt: string;
  predictions: number[];
  labeledPreds: LabeledPrediction[];
  labelFrequency: Partial<Record<SleepStageKey, number>>;
  totalTrials: number;
  samples: number[][];
  sleepRating: number | null;
  report: string;
  reportSaved: boolean;
  reportError?: string;
}

export type ThemeMode = "dark" | "light";

export interface AppPreferences {
  autoPlayWaveform: boolean;
  epochsPerWindow: number;
  compactTables: boolean;
}
