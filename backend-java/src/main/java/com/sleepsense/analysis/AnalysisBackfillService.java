package com.sleepsense.analysis;

import java.util.List;

import com.sleepsense.files.FileDocument;
import com.sleepsense.files.FileRepository;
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

    public AnalysisBackfillService(UserRepository users,
                                   FileRepository files,
                                   AnalysisRepository analyses,
                                   AnalysisMapper mapper) {
        this.users = users;
        this.files = files;
        this.analyses = analyses;
        this.mapper = mapper;
    }

    public int ensureForUser(ObjectId userId) {
        if (userId == null) {
            return 0;
        }
        UserDocument user = users.findById(userId).orElse(null);
        if (user == null || user.getFiles() == null || user.getFiles().isEmpty()) {
            return 0;
        }
        return backfill(user);
    }

    public int backfillAll() {
        List<UserDocument> allUsers = users.findAll();
        int created = 0;
        for (UserDocument user : allUsers) {
            if (user.getId() != null) {
                created += backfill(user);
            }
        }
        if (created > 0) {
            log.info("Backfilled {} legacy recording(s) into the analyses collection", created);
        }
        return created;
    }

    private int backfill(UserDocument user) {
        int created = 0;
        for (ObjectId fileId : user.getFiles()) {
            if (fileId == null || analyses.existsByUserIdAndRecordingId(user.getId(), fileId)) {
                continue;
            }
            FileDocument file = files.findById(fileId).orElse(null);
            if (file == null) {
                continue;
            }
            try {
                analyses.save(mapper.fromFile(
                        user.getId(), file, AnalysisMapper.SOURCE_LEGACY, LEGACY_MODEL_VERSION));
                created++;
            } catch (DuplicateKeyException race) {
                log.debug("Analysis already exists for user {} recording {}", user.getId(), fileId);
            }
        }
        return created;
    }
}
