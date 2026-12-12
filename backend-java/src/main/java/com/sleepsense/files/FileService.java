package com.sleepsense.files;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.sleepsense.common.error.ApiException;
import com.sleepsense.common.dto.MessageResponse;
import com.sleepsense.files.dto.CreateFileRequest;
import com.sleepsense.files.dto.CreateFileResponse;
import com.sleepsense.files.dto.DeleteFileRequest;
import com.sleepsense.files.dto.FileResponse;
import com.sleepsense.files.dto.UploadResponse;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class FileService {

    /** Matches the ML service default for {@code ML_MAX_EPOCHS}. */
    static final int MAX_PREDICTIONS = 20_000;
    private static final int MAX_STAGE_ID = 4;

    private final FileRepository files;
    private final UserRepository users;
    private final UploadService uploadService;

    public FileService(FileRepository files, UserRepository users, UploadService uploadService) {
        this.files = files;
        this.users = users;
        this.uploadService = uploadService;
    }

    /** Stores a recording and records its owner before anyone can refer to it. */
    public UploadResponse upload(ObjectId ownerId, MultipartFile file) {
        StoredUpload stored = uploadService.store(file);
        FileDocument recording = new FileDocument();
        recording.setOwnerId(ownerId);
        recording.setStatus(RecordingStatus.PENDING);
        recording.setStorageKey(stored.storageKey());
        recording.setPath(stored.path());
        try {
            files.save(recording);
        } catch (RuntimeException error) {
            uploadService.deleteQuietly(stored.path());
            throw error;
        }
        return new UploadResponse(stored.storageKey());
    }

    /** Saves the caller's own pending upload; {@code path} is the key from {@code /upload}. */
    public CreateFileResponse create(ObjectId ownerId, CreateFileRequest request) {
        if (isMissing(request.path()) || isMissing(request.report())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "All fields are required");
        }
        List<Integer> predictions = validPredictions(request.predictions());
        UserDocument user = users.findById(ownerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));

        // Unknown, already saved and someone else's uploads all get the same answer.
        if (files.claimPendingUpload(ownerId, request.path(), request.report(), request.sleepRating(),
                predictions, Instant.now().truncatedTo(ChronoUnit.MILLIS)) == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "File not found");
        }
        FileDocument saved = files
                .findByOwnerIdAndStorageKeyAndStatus(ownerId, request.path(), RecordingStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "File not found"));

        List<ObjectId> fileIds = user.getFiles() == null
                ? new ArrayList<>()
                : new ArrayList<>(user.getFiles());
        fileIds.add(saved.getId());
        user.setFiles(fileIds);
        users.save(user);

        return new CreateFileResponse("File uploaded successfully", FileResponse.from(saved));
    }

    public MessageResponse delete(ObjectId ownerId, DeleteFileRequest request) {
        if (isMissing(request.fileId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "User ID and File ID are required");
        }
        ObjectId fileId = parseId(request.fileId(), "File not found");
        if (files.deleteByIdAndOwnerIdAndStatus(fileId, ownerId, RecordingStatus.ACTIVE) == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "File not found");
        }
        users.findById(ownerId).filter(user -> user.getFiles() != null).ifPresent(user -> {
            List<ObjectId> remaining = new ArrayList<>(user.getFiles());
            if (remaining.removeIf(fileId::equals)) {
                user.setFiles(remaining);
                users.save(user);
            }
        });
        return new MessageResponse("File deleted successfully");
    }

    /** Opens the caller's own saved recording; nothing on disk is touched before that check. */
    public StoredFile open(ObjectId ownerId, String recordingId) {
        FileDocument recording = files.findByIdAndOwnerIdAndStatus(
                        parseId(recordingId, "File not found"), ownerId, RecordingStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "File not found"));
        return uploadService.open(recording.getStorageKey());
    }

    /** The caller's saved recordings, oldest first. */
    public List<FileResponse> listFor(ObjectId ownerId) {
        return files.findAllByOwnerIdAndStatusOrderByCreatedAtAscIdAsc(ownerId, RecordingStatus.ACTIVE)
                .stream()
                .map(FileResponse::from)
                .toList();
    }

    public List<String> idsFor(ObjectId ownerId) {
        return files.findActiveIdsByOwnerId(ownerId).stream()
                .map(recording -> recording.getId().toHexString())
                .toList();
    }

    private static List<Integer> validPredictions(List<Integer> predictions) {
        if (predictions == null) {
            return new ArrayList<>();
        }
        if (predictions.size() > MAX_PREDICTIONS
                || predictions.stream().anyMatch(stage -> stage == null || stage < 0 || stage > MAX_STAGE_ID)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid predictions");
        }
        return new ArrayList<>(predictions);
    }

    private static boolean isMissing(String value) {
        return value == null || value.isEmpty();
    }

    private static ObjectId parseId(String value, String errorMessage) {
        try {
            return new ObjectId(value);
        } catch (IllegalArgumentException error) {
            throw new ApiException(HttpStatus.NOT_FOUND, errorMessage);
        }
    }
}
