import { useEffect, useRef, useState, type DragEvent, type ChangeEvent } from "react";
import { Link } from "react-router-dom";
import { useQueryClient } from "@tanstack/react-query";
import { z } from "zod";
import {
  Activity,
  AlertCircle,
  CheckCircle2,
  FileCode2,
  FileText,
  Info,
  UploadCloud,
  X,
} from "lucide-react";
import { extractApiErrorMessage, isNetworkError } from "../../api/client";
import { createRecordingFile, uploadRawEegFile } from "../../api/files";
import { generateSleepReport, predictFromUpload } from "../../api/ml";
import {
  PipelineStepper,
  type PipelineStepItem,
} from "../../components/eeg/PipelineStepper";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "../../components/ui/Card";
import {
  ServerWakingBanner,
  type ServerState,
} from "../../components/ui/ServerWakingBanner";
import { useAnalysisSession } from "../../hooks/useAnalysisSession";
import { useServerHealth } from "../../hooks/useServerHealth";
import { useToast } from "../../hooks/useToast";
import { userRecordingsQueryKey } from "../../hooks/useUserRecordings";
import { getStoredUser } from "../../utils/auth";
import {
  extractEdfChannel,
  readEdfInfo,
  type EdfInfo,
} from "../../utils/edf";
import {
  computeSleepRatingFromPredictions,
  epochsToMinutes,
} from "../../utils/sleepStages";

const PIPELINE_STEPS: PipelineStepItem[] = [
  { id: 1, label: "Upload Recording", detail: "Validate & transfer EEG file" },
  { id: 2, label: "CNN-LSTM Staging", detail: "Classify 30-second epochs" },
  { id: 3, label: "Gemini Report", detail: "Summarize stage sequence" },
  { id: 4, label: "Save Record", detail: "Persist to MongoDB library" },
];

const LEGACY_PT_ENABLED = import.meta.env.VITE_ENABLE_LEGACY_PT === "true";
const SAFE_EXTENSIONS = [".sseeg", ".npy", ".edf"] as const;
const ACCEPTED_EXTENSIONS = LEGACY_PT_ENABLED
  ? [...SAFE_EXTENSIONS, ".pt"]
  : SAFE_EXTENSIONS;
const ACCEPTED_EXTENSIONS_LABEL = LEGACY_PT_ENABLED
  ? ".sseeg, .npy, .edf, or .pt"
  : ".sseeg, .npy, or .edf";
// Waveforms are ~60 KB of JSON per epoch, so only the first 16 hours are
// fetched for playback. Stages always cover the whole recording.
const WAVEFORM_EPOCHS = 2000;
const MAX_UPLOAD_BYTES = 64 * 1024 * 1024;
const MAX_SERVER_EDF_SIGNALS = 64;

const isEdf = (file: File) => file.name.toLowerCase().endsWith(".edf");

const needsExtraction = (file: File, edf: EdfInfo) =>
  file.size > MAX_UPLOAD_BYTES || edf.signalCount > MAX_SERVER_EDF_SIGNALS;

const eegFileSchema = z
  .instanceof(File)
  .refine(
    (file) =>
      ACCEPTED_EXTENSIONS.some((extension) =>
        file.name.toLowerCase().endsWith(extension)
      ),
    {
      error: `Unsupported file type. Please select a ${ACCEPTED_EXTENSIONS_LABEL} EEG recording file.`,
    }
  )
  .refine((file) => file.size > 0, {
    error: "The selected file is empty (0 bytes).",
  })
  // EDF files are checked after reading their header: only the EEG channel of a
  // large one is uploaded.
  .refine((file) => isEdf(file) || file.size <= MAX_UPLOAD_BYTES, {
    error: "File is too large. The maximum upload size is 64 MB.",
  });

const UploadPage = () => {
  const fileInputRef = useRef<HTMLInputElement>(null);
  const selectionRef = useRef(0);
  const queryClient = useQueryClient();
  const { toast } = useToast();
  const { session, setSession } = useAnalysisSession();
  const { status: healthStatus, retry: retryHealth } = useServerHealth();

  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [edfInfo, setEdfInfo] = useState<EdfInfo | null>(null);
  const [isDragging, setIsDragging] = useState(false);
  const [isProcessing, setIsProcessing] = useState(false);
  const [pipelineStep, setPipelineStep] = useState(0);
  const [uploadPercent, setUploadPercent] = useState(0);
  const [errorMessage, setErrorMessage] = useState("");
  const [serverState, setServerState] = useState<ServerState>("idle");
  const [completedRecordingId, setCompletedRecordingId] = useState<string | null>(
    null
  );

  const user = getStoredUser();

  useEffect(() => {
    if (healthStatus === "waking") {
      setServerState("waking");
    } else if (healthStatus === "online") {
      setServerState((prev) => (prev === "waking" ? "idle" : prev));
    }
  }, [healthStatus]);

  const validateAndSelectFile = async (file: File) => {
    const selection = ++selectionRef.current;
    setErrorMessage("");
    setCompletedRecordingId(null);

    const parsed = eegFileSchema.safeParse(file);
    if (!parsed.success) {
      setErrorMessage(parsed.error.issues[0]?.message ?? "Invalid file.");
      return;
    }

    let info: EdfInfo | null = null;
    if (isEdf(file)) {
      try {
        info = await readEdfInfo(file);
        if (needsExtraction(file, info) && info.extractedBytes > MAX_UPLOAD_BYTES) {
          throw new Error(
            "Even a single channel of this recording is over 64 MB. Resample it to 100 Hz or split it, then try again."
          );
        }
      } catch (error) {
        if (selection === selectionRef.current) {
          setErrorMessage(
            error instanceof Error ? error.message : "Could not read the EDF file."
          );
        }
        return;
      }
      // A newer choice was made while this header was being read.
      if (selection !== selectionRef.current) return;
    }

    setEdfInfo(info);
    setSelectedFile(file);
  };

  const handleFileChange = (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    if (file) void validateAndSelectFile(file);
  };

  const handleDrop = (event: DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    setIsDragging(false);
    const file = event.dataTransfer.files?.[0];
    if (file) void validateAndSelectFile(file);
  };

  const clearSelectedFile = () => {
    selectionRef.current += 1;
    setSelectedFile(null);
    setEdfInfo(null);
    setErrorMessage("");
    if (fileInputRef.current) {
      fileInputRef.current.value = "";
    }
  };

  const handleAnalyze = async () => {
    if (!user?._id) {
      setErrorMessage("Your session has expired. Please sign in again.");
      return;
    }
    if (!selectedFile) {
      setErrorMessage(
        `Please select a ${ACCEPTED_EXTENSIONS_LABEL} EEG file before starting analysis.`
      );
      return;
    }

    setErrorMessage("");
    setCompletedRecordingId(null);
    setServerState("idle");
    setIsProcessing(true);
    setPipelineStep(1);
    setUploadPercent(0);

    try {
      const uploadFile =
        edfInfo && needsExtraction(selectedFile, edfInfo)
          ? await extractEdfChannel(selectedFile, edfInfo)
          : selectedFile;

      const [predictResult, uploadResult] = await Promise.all([
        predictFromUpload(uploadFile, 1, WAVEFORM_EPOCHS, (pct) => {
          setUploadPercent(pct);
          if (pct >= 100) setPipelineStep(2);
        }),
        uploadRawEegFile(uploadFile).catch(() => null),
      ]);

      setPipelineStep(2);
      setServerState("idle");
      const predictions =
        predictResult.all_predictions ?? predictResult.predictions ?? [];
      if (predictions.length < (predictResult.total_trials ?? 0)) {
        throw new Error(
          `The ML service returned stages for only ${predictions.length} of ${predictResult.total_trials} epochs. Update the ML service and try again.`
        );
      }
      const sleepRating = computeSleepRatingFromPredictions(predictions);
      const savedPath = uploadResult?.url || selectedFile.name;

      setPipelineStep(3);
      let generatedReport = "";
      let reportError: string | undefined;

      try {
        const reportRes = await generateSleepReport(predictions);
        generatedReport = reportRes.sleep_report || "";
      } catch (err) {
        reportError = extractApiErrorMessage(
          err,
          "Sleep report generation failed."
        );
      }

      let createdId: string | undefined;
      let saved = false;

      if (generatedReport && !uploadResult) {
        reportError = "The recording could not be stored, so it was not saved.";
      } else if (generatedReport) {
        setPipelineStep(4);
        const created = await createRecordingFile({
          userId: user._id,
          path: savedPath,
          report: generatedReport,
          sleepRating: sleepRating !== null ? sleepRating.toFixed(2) : undefined,
          predictions,
        });
        createdId = created.file?._id;
        saved = true;
        setCompletedRecordingId(createdId ?? null);

        await queryClient.invalidateQueries({
          queryKey: userRecordingsQueryKey(user._id),
        });
      }

      setSession({
        recordingId: createdId,
        fileName: selectedFile.name,
        filePath: savedPath,
        fileSizeBytes: selectedFile.size,
        analyzedAt: new Date().toISOString(),
        predictions,
        labeledPreds: predictResult.labeled_preds ?? [],
        labelFrequency:
          predictResult.total_label_frequency ??
          predictResult.label_frequency ??
          {},
        totalTrials: predictResult.total_trials ?? predictions.length,
        samples: predictResult.samples ?? [],
        sleepRating,
        report: generatedReport,
        reportSaved: saved,
        reportError,
      });

      if (reportError) {
        toast({
          variant: "info",
          title: generatedReport
            ? "Analysis ready (not saved)"
            : "Predictions ready (report unavailable)",
          description: reportError,
        });
      } else {
        toast({
          variant: "success",
          title: "EEG analysis complete",
          description: `${predictions.length} epochs classified and saved.`,
        });
      }
    } catch (error) {
      const msg = extractApiErrorMessage(
        error,
        `Analysis failed. Ensure the file is a valid EEG recording (${ACCEPTED_EXTENSIONS_LABEL}).`
      );
      setServerState(isNetworkError(error) ? "waking" : "error");
      setErrorMessage(msg);
      toast({
        variant: "error",
        title: isNetworkError(error) ? "Server is waking up" : "Analysis failed",
        description: msg,
      });
    } finally {
      setIsProcessing(false);
      setPipelineStep(0);
    }
  };

  const handleRetryServer = () => {
    setServerState("waking");
    retryHealth();
    if (selectedFile && !isProcessing) {
      void handleAnalyze();
    }
  };

  return (
    <div className="space-y-6">
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
        {/* Main Upload Dropzone Card */}
        <Card className="lg:col-span-8">
          <CardHeader>
            <div>
              <CardTitle>EEG Recording Ingestion</CardTitle>
              <CardDescription>
                Upload a {ACCEPTED_EXTENSIONS_LABEL} EEG recording to classify
                sleep stages and generate a report
              </CardDescription>
            </div>
            <Badge variant="info">.sseeg / .npy / .edf</Badge>
          </CardHeader>

          <CardContent className="space-y-5">
            <div
              onDragOver={(e) => {
                e.preventDefault();
                if (!isProcessing) setIsDragging(true);
              }}
              onDragLeave={() => setIsDragging(false)}
              onDrop={handleDrop}
              className={`rounded-lg border-2 border-dashed p-8 text-center transition-colors ${
                isDragging
                  ? "border-accent bg-accent-soft"
                  : "border-line-strong bg-canvas hover:border-accent/50"
              }`}
            >
              <input
                ref={fileInputRef}
                id="eeg-pt-upload"
                type="file"
                accept={ACCEPTED_EXTENSIONS.join(",")}
                onChange={handleFileChange}
                disabled={isProcessing}
                className="sr-only"
              />

              {!selectedFile ? (
                <label
                  htmlFor="eeg-pt-upload"
                  className="flex flex-col items-center cursor-pointer"
                >
                  <div className="mb-3 flex h-12 w-12 items-center justify-center rounded-lg border border-line bg-surface text-accent">
                    <UploadCloud className="h-6 w-6" aria-hidden="true" />
                  </div>
                  <p className="text-sm font-medium text-ink">
                    Drop your{" "}
                    <span className="font-mono">.sseeg</span>,{" "}
                    <span className="font-mono">.npy</span>, or{" "}
                    <span className="font-mono">.edf</span> recording here, or{" "}
                    <span className="text-accent underline underline-offset-4">
                      browse files
                    </span>
                  </p>
                  <p className="mt-1.5 text-xs text-ink-muted">
                    Safe container: <span className="font-mono">.sseeg</span>{" "}
                    or <span className="font-mono">.npy</span> (30 s epochs ×
                    3000 samples @ 100 Hz), up to 64 MB. Larger{" "}
                    <span className="font-mono">.edf</span> files are reduced to
                    their EEG channel before upload.
                  </p>
                </label>
              ) : (
                <div className="flex items-center justify-between gap-4 text-left max-w-lg mx-auto rounded-md border border-line bg-surface p-3.5">
                  <div className="flex items-center gap-3 min-w-0">
                    <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-accent-soft text-accent border border-accent/25">
                      <FileCode2 className="h-5 w-5" />
                    </span>
                    <div className="min-w-0">
                      <p className="text-sm font-medium text-ink truncate">
                        {selectedFile.name}
                      </p>
                      <p className="text-xs text-ink-muted tabular-nums">
                        {(selectedFile.size / (1024 * 1024)).toFixed(2)} MB ·
                        Ready for staging
                      </p>
                      {edfInfo && (
                        <p className="mt-0.5 text-xs text-ink-muted tabular-nums">
                          Channel: {edfInfo.channelLabel} ·{" "}
                          {(edfInfo.durationSeconds / 3600).toFixed(1)} h
                          {needsExtraction(selectedFile, edfInfo) &&
                            ` · uploads ${(edfInfo.extractedBytes / (1024 * 1024)).toFixed(1)} MB`}
                        </p>
                      )}
                    </div>
                  </div>
                  <button
                    type="button"
                    onClick={clearSelectedFile}
                    disabled={isProcessing}
                    aria-label="Remove selected file"
                    className="rounded-md p-1.5 text-ink-muted hover:bg-subtle hover:text-ink disabled:opacity-40 cursor-pointer"
                  >
                    <X className="h-4 w-4" />
                  </button>
                </div>
              )}
            </div>

            {selectedFile && edfInfo && !edfInfo.isLabelledEeg && (
              <div
                role="status"
                className="flex items-start gap-2.5 rounded-md border border-warning/40 bg-warning-soft px-4 py-3 text-xs text-warning"
              >
                <AlertCircle className="h-4 w-4 shrink-0 mt-0.5" />
                <span>
                  No channel in this file is labelled EEG, so the first channel (
                  {edfInfo.channelLabel}) will be used. The model was trained on
                  scalp EEG recorded during sleep, so stages for other signals,
                  such as intracranial electrodes, are not meaningful.
                </span>
              </div>
            )}

            <ServerWakingBanner state={serverState} onRetry={handleRetryServer} />

            {errorMessage && (
              <div
                role="alert"
                className="flex items-start gap-2.5 rounded-md border border-danger/40 bg-danger-soft px-4 py-3 text-xs text-danger"
              >
                <AlertCircle className="h-4 w-4 shrink-0 mt-0.5" />
                <span>{errorMessage}</span>
              </div>
            )}

            {isProcessing && (
              <PipelineStepper
                steps={PIPELINE_STEPS}
                currentStep={pipelineStep}
                uploadPercent={uploadPercent}
              />
            )}

            <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
              <p className="text-xs text-ink-muted">
                Inference runs on the ML FastAPI CNN-LSTM endpoint; reports
                persist to MongoDB.
              </p>
              <Button
                size="lg"
                disabled={!selectedFile || isProcessing}
                onClick={handleAnalyze}
              >
                {isProcessing ? "Processing Pipeline..." : "Run Sleep Analysis"}
              </Button>
            </div>
          </CardContent>
        </Card>

        {/* Instructions & Format Guide */}
        <Card className="lg:col-span-4">
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <Info className="h-4 w-4 text-accent" />
              Recording Specifications
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-4 text-xs text-ink-secondary">
            <div className="space-y-1">
              <p className="font-semibold text-ink">
                1. Supported File Format
              </p>
              <p className="text-ink-muted leading-relaxed">
                Safe <code className="font-mono">.sseeg</code> v1 (30 s × 3000
                samples @ 100 Hz), <code className="font-mono">.npy</code>{" "}
                float arrays, or <code className="font-mono">.edf</code>{" "}
                recordings, which are resampled to 100 Hz. Legacy{" "}
                <code className="font-mono">.pt</code> pickles are disabled by
                default.
              </p>
            </div>
            <div className="space-y-1">
              <p className="font-semibold text-ink">
                2. Signal Processing
              </p>
              <p className="text-ink-muted leading-relaxed">
                Epochs (30 seconds each at 100 Hz) are band-pass filtered and
                scaled, then staged together with the neighbouring epochs.
              </p>
            </div>
            <div className="space-y-1">
              <p className="font-semibold text-ink">
                3. Output Artifacts
              </p>
              <p className="text-ink-muted leading-relaxed">
                Produces Wake, N1, N2, N3, and REM classifications, mA
                stimulation cues, overall sleep rating, and a plain-text Gemini
                sleep report.
              </p>
            </div>
          </CardContent>
        </Card>
      </div>

      {/* Analysis Completion Summary Card */}
      {session && !isProcessing && (
        <Card className="border-success/35">
          <CardContent className="p-5 sm:p-6 flex flex-col md:flex-row md:items-center md:justify-between gap-4">
            <div className="flex items-start gap-3.5">
              <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-success-soft text-success border border-success/35">
                <CheckCircle2 className="h-5 w-5" />
              </span>
              <div>
                <div className="flex flex-wrap items-center gap-2">
                  <h2 className="text-sm font-semibold text-ink">
                    Latest Analysis Ready: {session.fileName}
                  </h2>
                  {session.reportSaved ? (
                    <Badge variant="success">Saved to Library</Badge>
                  ) : (
                    <Badge variant="warning">Report Not Saved</Badge>
                  )}
                </div>
                <p className="mt-1 text-xs text-ink-muted tabular-nums">
                  {session.predictions.length} epochs classified ·{" "}
                  {epochsToMinutes(session.predictions.length).toFixed(1)} min
                  duration · Sleep Rating:{" "}
                  {session.sleepRating !== null
                    ? `${session.sleepRating.toFixed(2)} / 5.0`
                    : "N/A"}
                </p>
                {session.reportError && (
                  <p className="mt-1 text-xs text-warning">
                    Report note: {session.reportError}
                  </p>
                )}
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2.5 shrink-0">
              <Link to="/analysis">
                <Button size="md">
                  <Activity className="h-4 w-4" />
                  Open Sleep Analysis
                </Button>
              </Link>
              {session.report && (
                <Link
                  to={
                    completedRecordingId
                      ? `/reports?id=${encodeURIComponent(completedRecordingId)}`
                      : "/reports"
                  }
                >
                  <Button variant="outline" size="md">
                    <FileText className="h-4 w-4" />
                    View AI Report
                  </Button>
                </Link>
              )}
            </div>
          </CardContent>
        </Card>
      )}
    </div>
  );
};

export default UploadPage;
