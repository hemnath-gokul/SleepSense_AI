package com.sleepsense.files;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import com.sleepsense.analysis.AnalysisRepository;
import com.sleepsense.common.error.ApiException;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Deletes a recording and everything derived from it.
 *
 * <p>MongoDB and the disk cannot share a transaction, so the recording is first
 * marked {@code DELETING}, which hides it at once. Each following step can be
 * repeated safely, and the record goes last: while it exists, the work can be
 * picked up again.</p>
 */
@Service
public class RecordingDeletionService {

    static final int MAX_AUTOMATIC_ATTEMPTS = 5;
    static final int RECOVERY_BATCH = 50;
    /** Leaves running deletions alone and spaces out retries. */
    static final Duration QUIET_PERIOD = Duration.ofMinutes(5);

    private static final Logger log = LoggerFactory.getLogger(RecordingDeletionService.class);

    private final FileRepository files;
    private final UserRepository users;
    private final AnalysisRepository analyses;
    private final UploadService uploads;

    public RecordingDeletionService(FileRepository files, UserRepository users,
                                    AnalysisRepository analyses, UploadService uploads) {
        this.files = files;
        this.users = users;
        this.analyses = analyses;
        this.uploads = uploads;
    }

    /** Starts the owner's deletion, or resumes one that was interrupted. */
    public void delete(ObjectId ownerId, ObjectId recordingId) {
        Optional<FileDocument> active =
                files.findByIdAndOwnerIdAndStatus(recordingId, ownerId, RecordingStatus.ACTIVE);
        active.ifPresent(this::requireExclusive);
        boolean started = active.isPresent() && files.markDeleting(recordingId, ownerId, now()) == 1;
        FileDocument recording = started ? active.get()
                : files.findStartedDeletion(recordingId, ownerId)
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "File not found"));
        try {
            finish(recording);
        } catch (ApiException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            logFailure(recording, error);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The recording is hidden, but could not be fully deleted yet");
        }
    }

    /**
     * Retries deletions that started and then stopped part-way. One call handles
     * at most {@link #RECOVERY_BATCH} recordings, and each recording is retried at
     * most {@link #MAX_AUTOMATIC_ATTEMPTS} times.
     *
     * @return how many deletions were completed
     */
    public int recoverInterrupted() {
        int completed = 0;
        for (FileDocument recording : files.findInterruptedDeletions(
                MAX_AUTOMATIC_ATTEMPTS, now().minus(QUIET_PERIOD), PageRequest.of(0, RECOVERY_BATCH))) {
            if (retry(recording) == Outcome.COMPLETED) {
                completed++;
            }
        }
        return completed;
    }

    /** What one cleanup run did. */
    public record CleanupResult(int removed, int quarantined, int failed) {
    }

    /**
     * Removes uploads that were never saved, finishing its own interrupted work
     * first. One call handles at most {@link #RECOVERY_BATCH} uploads. An upload
     * whose file is shared or outside the upload directory is quarantined and kept.
     */
    public CleanupResult removeExpiredUploads(Duration expireAfter) {
        int removed = 0;
        int quarantined = 0;
        int failed = 0;
        Instant createdBefore = now().minus(expireAfter);

        List<FileDocument> interrupted = files.findInterruptedCleanups(
                MAX_AUTOMATIC_ATTEMPTS, now().minus(QUIET_PERIOD), PageRequest.of(0, RECOVERY_BATCH));
        for (FileDocument upload : interrupted) {
            switch (retry(upload)) {
                case COMPLETED -> removed++;
                case FAILED -> failed++;
                case TAKEN -> { }
            }
        }
        int remaining = RECOVERY_BATCH - interrupted.size();
        List<FileDocument> expired = remaining == 0 ? List.of()
                : files.findExpiredUploads(createdBefore, PageRequest.of(0, remaining));
        for (FileDocument upload : expired) {
            try {
                if (!isExclusive(upload)) {
                    quarantined += (int) files.quarantineExpiredUpload(upload.getId(), createdBefore, now());
                } else if (files.claimExpiredUpload(upload.getId(), createdBefore, now()) == 1) {
                    finish(upload);
                    removed++;
                }
            } catch (IOException | RuntimeException error) {
                logFailure(upload, error);
                failed++;
            }
        }
        CleanupResult result = new CleanupResult(removed, quarantined, failed);
        if (removed + quarantined + failed > 0) {
            log.info("Unsaved upload cleanup: {} removed, {} quarantined, {} failed", removed, quarantined, failed);
        }
        return result;
    }

    private enum Outcome { COMPLETED, FAILED, TAKEN }

    private Outcome retry(FileDocument recording) {
        int attempts = recording.getDeletionAttempts();
        try {
            if (files.claimDeletionAttempt(recording.getId(), attempts, now()) == 0) {
                return Outcome.TAKEN;
            }
            finish(recording);
            return Outcome.COMPLETED;
        } catch (IOException | RuntimeException error) {
            logFailure(recording, error);
            if (attempts + 1 >= MAX_AUTOMATIC_ATTEMPTS) {
                log.error("Gave up deleting recording {}; it stays hidden and needs a manual check",
                        recording.getId());
            }
            return Outcome.FAILED;
        }
    }

    /**
     * Call after writing an analysis or a user reference. If the recording was
     * deleted meanwhile, that late write would otherwise be left behind.
     */
    public void discardIfDeleted(ObjectId ownerId, ObjectId recordingId) {
        if (!files.existsByIdAndStatusNot(recordingId, RecordingStatus.DELETING)) {
            removeDerivedData(ownerId, recordingId);
        }
    }

    private void finish(FileDocument recording) throws IOException {
        requireExclusive(recording);
        uploads.delete(recording.getStorageKey());
        removeDerivedData(recording.getOwnerId(), recording.getId());
        files.deleteByIdAndOwnerIdAndStatus(
                recording.getId(), recording.getOwnerId(), RecordingStatus.DELETING);
    }

    private void removeDerivedData(ObjectId ownerId, ObjectId recordingId) {
        analyses.deleteByUserIdAndRecordingId(ownerId, recordingId);
        users.unlinkRecording(ownerId, recordingId);
    }

    /** Anything another record or user also refers to is left for manual review. */
    private void requireExclusive(FileDocument recording) {
        if (!isExclusive(recording)) {
            throw new ApiException(HttpStatus.CONFLICT, "This recording needs a manual check before it can be deleted");
        }
    }

    private boolean isExclusive(FileDocument recording) {
        ObjectId id = recording.getId();
        ObjectId ownerId = recording.getOwnerId();
        String key = recording.getStorageKey();
        if (!uploads.isOwnFile(key, recording.getPath())
                || files.existsAnotherWithFile(id, key, "(^|[/\\\\])" + key.replace(".", "\\.") + "$")
                || analyses.existsByRecordingIdAndUserIdNot(id, ownerId)
                || users.existsAnotherWithRecording(ownerId, id)) {
            log.warn("Refused to delete recording {}: its file is shared or outside the upload directory", id);
            return false;
        }
        return true;
    }

    /** File system messages contain server paths, so only the error type is logged. */
    private static void logFailure(FileDocument recording, Exception error) {
        log.warn("Deletion of recording {} did not finish: {}",
                recording.getId(), error.getClass().getSimpleName());
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }
}
