package com.sleepsense.analysis;

import java.util.List;

import com.sleepsense.files.FileDocument;
import com.sleepsense.files.FileRepository;
import com.sleepsense.files.RecordingDeletionService;
import com.sleepsense.files.RecordingStatus;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * Idempotent migration from the legacy {@code files} collection to
 * {@code analyses}.
 *
 * <p>The unique {@code (userId, recordingId)} index is the source of truth. A
 * concurrent or repeated run either sees the existing document or catches the
 * duplicate-key race, so no analysis is ever created twice. Read-time backfill
 * means a v1 caller always sees a recording even if the startup scan was
 * disabled.</p>
 */
@Service
public class AnalysisBackfillService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisBackfillService.class);
    static final String LEGACY_MODEL_VERSION = "legacy";

    private final UserRepository users;
    private final FileRepository files;
    private final AnalysisRepository analyses;
    private final AnalysisMapper mapper;
    private final RecordingDeletionService deletions;

    public AnalysisBackfillService(UserRepository users,
                                   FileRepository files,
                                   AnalysisRepository analyses,
                                   AnalysisMapper mapper,
                                   RecordingDeletionService deletions) {
        this.users = users;
        this.files = files;
        this.analyses = analyses;
        this.mapper = mapper;
        this.deletions = deletions;
    }

    public int ensureForUser(ObjectId userId) {
        if (userId == null) {
            return 0;
        }
        return backfill(userId);
    }

    public int backfillAll() {
        List<UserDocument> allUsers = users.findAll();
        int created = 0;
        for (UserDocument user : allUsers) {
            if (user.getId() != null) {
                created += backfill(user.getId());
            }
        }
        if (created > 0) {
            log.info("Backfilled {} legacy recording(s) into the analyses collection", created);
        }
        return created;
    }

    /** Uses recorded ownership only; a user's {@code files} list proves nothing. */
    private int backfill(ObjectId ownerId) {
        int created = 0;
        for (FileDocument file : files.findActiveIdsByOwnerId(ownerId)) {
            ObjectId fileId = file.getId();
            if (analyses.existsByUserIdAndRecordingId(ownerId, fileId)) {
                continue;
            }
            FileDocument recording = files
                    .findByIdAndOwnerIdAndStatus(fileId, ownerId, RecordingStatus.ACTIVE)
                    .orElse(null);
            if (recording == null) {
                continue;
            }
            try {
                analyses.save(mapper.fromFile(
                        ownerId, recording, AnalysisMapper.SOURCE_LEGACY, LEGACY_MODEL_VERSION));
                deletions.discardIfDeleted(ownerId, fileId);
                created++;
            } catch (DuplicateKeyException race) {
                log.debug("Analysis already exists for user {} recording {}", ownerId, fileId);
            }
        }
        return created;
    }
}
