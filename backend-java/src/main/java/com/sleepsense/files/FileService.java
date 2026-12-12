package com.sleepsense.files;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.sleepsense.common.error.ApiException;
import com.sleepsense.common.dto.MessageResponse;
import com.sleepsense.files.dto.CreateFileRequest;
import com.sleepsense.files.dto.CreateFileResponse;
import com.sleepsense.files.dto.DeleteFileRequest;
import com.sleepsense.files.dto.FileResponse;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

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

    public CreateFileResponse create(CreateFileRequest request) {
        if (isMissing(request.userId()) || isMissing(request.path()) || isMissing(request.report())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "All fields are required");
        }

        List<Integer> predictions = validPredictions(request.predictions());

        ObjectId userId = parseId(request.userId(), "User not found");
        UserDocument user = users.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));

        FileDocument file = new FileDocument();
        file.setPath(uploadService.confinePath(request.path()));
        file.setReport(request.report());
        file.setSleepRating(request.sleepRating());
        file.setPredictions(predictions);
        FileDocument saved = files.save(file);

        List<ObjectId> fileIds = user.getFiles() == null
                ? new ArrayList<>()
                : new ArrayList<>(user.getFiles());
        fileIds.add(saved.getId());
        user.setFiles(fileIds);
        users.save(user);

        return new CreateFileResponse("File uploaded successfully", FileResponse.from(saved));
    }

    public MessageResponse delete(DeleteFileRequest request) {
        if (isMissing(request.userId()) || isMissing(request.fileId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "User ID and File ID are required");
        }

        ObjectId userId = parseId(request.userId(), "User not found");
        ObjectId fileId = parseId(request.fileId(), "File not found");

        UserDocument user = users.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));
        // Same answer as an unknown id, so another user's recordings are neither
        // deletable nor discoverable.
        if (user.getFiles() == null || !user.getFiles().contains(fileId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "File not found");
        }
        FileDocument file = files.findById(fileId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "File not found"));

        List<ObjectId> remaining = new ArrayList<>(user.getFiles());
        remaining.removeIf(id -> Objects.equals(id, fileId));
        user.setFiles(remaining);
        users.save(user);

        files.delete(file);
        return new MessageResponse("File deleted successfully");
    }

    /**
     * Resolves the ordered file documents referenced by a user profile, which is
     * what the legacy {@code populate("files")} call returned.
     */
    public List<FileResponse> resolveFiles(List<ObjectId> fileIds) {
        if (fileIds == null || fileIds.isEmpty()) {
            return List.of();
        }
        Map<String, FileDocument> byId = files.findAllByIdIn(fileIds).stream()
                .collect(Collectors.toMap(
                        document -> document.getId().toHexString(),
                        Function.identity(),
                        (first, second) -> first));
        return fileIds.stream()
                .map(ObjectId::toHexString)
                .map(byId::get)
                .filter(Objects::nonNull)
                .map(FileResponse::from)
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
