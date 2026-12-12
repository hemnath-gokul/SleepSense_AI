package com.sleepsense.analysis;

import java.util.ArrayList;
import java.util.List;

import com.sleepsense.analysis.dto.AnalysisDetailResponse;
import com.sleepsense.analysis.ml.MlClient;
import com.sleepsense.analysis.ml.MlClient.MlPredictionResult;
import com.sleepsense.analysis.ml.MlHealthResponse;
import com.sleepsense.analysis.ml.MlReportResponse;
import com.sleepsense.analysis.ml.MlRequestException;
import com.sleepsense.common.config.MlProperties;
import com.sleepsense.common.error.ApiException;
import com.sleepsense.files.FileDocument;
import com.sleepsense.files.FileRepository;
import com.sleepsense.files.RecordingStatus;
import com.sleepsense.files.StoredUpload;
import com.sleepsense.files.UploadService;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Runs the inference pipeline for an authenticated user and persists both the
 * legacy recording and the v1 analysis.
 *
 * <p>Keeping the legacy {@code files} document in sync means the existing
 * Recordings page and the new history API see the same recording. The uploaded
 * file is removed if any downstream stage fails so a rejected recording does
 * not leak disk space.</p>
 */
@Service
public class AnalysisIngestService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisIngestService.class);

    private final UserRepository users;
    private final FileRepository files;
    private final AnalysisRepository analyses;
    private final UploadService uploadService;
    private final MlClient mlClient;
    private final AnalysisMapper mapper;
    private final MlProperties mlProperties;

    public AnalysisIngestService(UserRepository users,
                                 FileRepository files,
                                 AnalysisRepository analyses,
                                 UploadService uploadService,
                                 MlClient mlClient,
                                 AnalysisMapper mapper,
                                 MlProperties mlProperties) {
        this.users = users;
        this.files = files;
        this.analyses = analyses;
        this.uploadService = uploadService;
        this.mlClient = mlClient;
        this.mapper = mapper;
        this.mlProperties = mlProperties;
    }

    public AnalysisDetailResponse ingest(String userId, MultipartFile file, boolean generateReport) {
        ObjectId id = AnalysisService.requireUserId(userId);
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "No file uploaded");
        }
        UserDocument user = users.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));

        StoredUpload upload = uploadService.store(file);
        boolean persisted = false;
        try {
            MlHealthResponse health = health();
            MlPredictionResult result = predict(upload.path());
            List<Integer> predictions = result.predictions();
            if (predictions.isEmpty()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "Recording could not be analyzed");
            }

            String report = generateReport ? report(predictions) : "";
            FileDocument recording = saveRecording(id, upload, report, predictions);
            link(user, recording.getId());

            AnalysisDocument analysis = mapper.fromFile(
                    id, recording, AnalysisMapper.SOURCE_ML, modelVersion(health),
                    result.predictionMode(), result.inferenceBackend());
            AnalysisDocument saved = analyses.save(analysis);
            persisted = true;
            return mapper.toDetail(saved);
        } finally {
            if (!persisted) {
                uploadService.deleteQuietly(upload.path());
            }
        }
    }

    private MlHealthResponse health() {
        try {
            MlHealthResponse health = mlClient.health();
            if (health == null || !"ok".equalsIgnoreCase(health.status())) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Analysis service unavailable");
            }
            if (mlProperties.requireReady()
                    && (Boolean.TRUE.equals(health.degraded()) || Boolean.FALSE.equals(health.ready()))) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Analysis service is degraded");
            }
            return health;
        } catch (ApiException error) {
            throw error;
        } catch (RuntimeException error) {
            log.warn("ML health check failed: {}", error.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Analysis service unavailable");
        }
    }

    private MlPredictionResult predict(String filePath) {
        try {
            return mlClient.predictAllWithMetadata(filePath);
        } catch (MlRequestException error) {
            log.warn("ML rejected recording: status={}", error.getStatus());
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "Recording could not be analyzed");
        } catch (RuntimeException error) {
            log.warn("ML prediction failed: {}", error.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Analysis service unavailable");
        }
    }

    private String report(List<Integer> predictions) {
        try {
            MlReportResponse response = mlClient.generateReport(predictions);
            return response == null || response.sleepReport() == null ? "" : response.sleepReport();
        } catch (MlRequestException error) {
            log.warn("ML rejected report request: status={}", error.getStatus());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Report generation unavailable");
        } catch (RuntimeException error) {
            log.warn("ML report generation failed: {}", error.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Report generation unavailable");
        }
    }

    private FileDocument saveRecording(ObjectId ownerId, StoredUpload upload, String report, List<Integer> predictions) {
        FileDocument recording = new FileDocument();
        recording.setOwnerId(ownerId);
        recording.setStatus(RecordingStatus.ACTIVE);
        recording.setStorageKey(upload.storageKey());
        recording.setPath(upload.path());
        recording.setReport(report);
        recording.setPredictions(predictions);
        return files.save(recording);
    }

    private void link(UserDocument user, ObjectId fileId) {
        List<ObjectId> ids = user.getFiles() == null
                ? new ArrayList<>()
                : new ArrayList<>(user.getFiles());
        ids.add(fileId);
        user.setFiles(ids);
        users.save(user);
    }

    private static String modelVersion(MlHealthResponse health) {
        String version = health.modelVersion();
        return version == null || version.isBlank() ? MlClient.DEFAULT_MODEL_VERSION : version;
    }
}
