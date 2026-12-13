package com.sleepsense.files;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.bson.types.ObjectId;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.Update;

/**
 * Request handling must use the owner-scoped methods below, never the inherited
 * {@code findById}, {@code findAll} or {@code deleteById}.
 */
public interface FileRepository extends MongoRepository<FileDocument, ObjectId> {

    List<FileDocument> findAllByOwnerIdAndStatusOrderByCreatedAtAscIdAsc(ObjectId ownerId, RecordingStatus status);

    Optional<FileDocument> findByOwnerIdAndStorageKeyAndStatus(
            ObjectId ownerId, String storageKey, RecordingStatus status);

    Optional<FileDocument> findByIdAndOwnerIdAndStatus(ObjectId id, ObjectId ownerId, RecordingStatus status);

    boolean existsByIdAndOwnerIdAndStatus(ObjectId id, ObjectId ownerId, RecordingStatus status);

    long deleteByIdAndOwnerIdAndStatus(ObjectId id, ObjectId ownerId, RecordingStatus status);

    /** Only ids are loaded, so a login or history page does not read every report. */
    @Query(value = "{ 'ownerId': ?0, 'status': 'ACTIVE' }", fields = "{ '_id': 1 }", sort = "{ 'createdAt': 1, '_id': 1 }")
    List<FileDocument> findActiveIdsByOwnerId(ObjectId ownerId);

    /**
     * Turns the caller's own pending upload into a saved recording in one step,
     * so an upload can be claimed once and only by whoever uploaded it.
     *
     * @return 1 when claimed, 0 when there is no such pending upload for this owner
     */
    @Query("{ 'ownerId': ?0, 'storageKey': ?1, 'status': 'PENDING' }")
    @Update("{ '$set': { 'status': 'ACTIVE', 'report': ?2, 'sleepRating': ?3, 'predictions': ?4, 'updatedAt': ?5 } }")
    long claimPendingUpload(ObjectId ownerId, String storageKey, String report, String sleepRating,
                            List<Integer> predictions, Instant updatedAt);

    /**
     * Commits to deleting the caller's recording. This one write hides it and
     * erases its report, so nothing readable is left if a later step fails.
     *
     * @return 1 for the request that started the deletion, otherwise 0
     */
    @Query("{ '_id': ?0, 'ownerId': ?1, 'status': 'ACTIVE' }")
    @Update("{ '$set': { 'status': 'DELETING', 'deletionRequestedAt': ?2, 'deletionAttempts': 0, 'updatedAt': ?2 }, "
            + "'$unset': { 'report': '', 'predictions': '', 'sleepRating': '' } }")
    long markDeleting(ObjectId id, ObjectId ownerId, Instant now);

    @Query("{ '_id': ?0, 'ownerId': ?1, 'status': 'DELETING', 'deletionRequestedAt': { '$ne': null } }")
    Optional<FileDocument> findStartedDeletion(ObjectId id, ObjectId ownerId);

    /** Deletions the owner asked for; expired uploads are removed without asking, so they are left out. */
    @Query(value = "{ 'ownerId': ?0, 'status': 'DELETING', 'deletionRequestedAt': { '$ne': null }, "
            + "'expiredUpload': { '$ne': true } }",
            fields = "{ 'createdAt': 1, 'deletionRequestedAt': 1 }", sort = "{ 'deletionRequestedAt': 1, '_id': 1 }")
    List<FileDocument> findUnfinishedDeletions(ObjectId ownerId);

    @Query(value = "{ 'status': 'DELETING', 'deletionRequestedAt': { '$ne': null }, "
            + "'deletionAttempts': { '$lt': ?0 }, 'updatedAt': { '$lt': ?1 } }", sort = "{ 'updatedAt': 1 }")
    List<FileDocument> findInterruptedDeletions(int maxAttempts, Instant quietSince, Pageable limit);

    @Query(value = "{ 'status': 'DELETING', 'expiredUpload': true, 'deletionRequestedAt': { '$ne': null }, "
            + "'deletionAttempts': { '$lt': ?0 }, 'updatedAt': { '$lt': ?1 } }", sort = "{ 'updatedAt': 1 }")
    List<FileDocument> findInterruptedCleanups(int maxAttempts, Instant quietSince, Pageable limit);

    /** An upload without an owner or a creation time never matches. */
    @Query(value = "{ 'status': 'PENDING', 'ownerId': { '$ne': null }, 'createdAt': { '$lt': ?0 } }",
            sort = "{ 'createdAt': 1 }")
    List<FileDocument> findExpiredUploads(Instant createdBefore, Pageable limit);

    /**
     * Takes an expired upload for removal. This and {@link #claimPendingUpload}
     * both require {@code PENDING}, so an upload is either saved or removed.
     */
    @Query("{ '_id': ?0, 'status': 'PENDING', 'ownerId': { '$ne': null }, 'createdAt': { '$lt': ?1 } }")
    @Update("{ '$set': { 'status': 'DELETING', 'expiredUpload': true, 'deletionRequestedAt': ?2, "
            + "'deletionAttempts': 0, 'updatedAt': ?2 } }")
    long claimExpiredUpload(ObjectId id, Instant createdBefore, Instant now);

    @Query("{ '_id': ?0, 'status': 'PENDING', 'createdAt': { '$lt': ?1 } }")
    @Update("{ '$set': { 'status': 'QUARANTINED', 'updatedAt': ?2 } }")
    long quarantineExpiredUpload(ObjectId id, Instant createdBefore, Instant now);

    /** Counts the attempt before it runs; only one worker can take each attempt. */
    @Query("{ '_id': ?0, 'status': 'DELETING', 'deletionAttempts': ?1 }")
    @Update("{ '$inc': { 'deletionAttempts': 1 }, '$set': { 'updatedAt': ?2 } }")
    long claimDeletionAttempt(ObjectId id, int attemptsSoFar, Instant now);

    /** Older records may hold only a path, so both fields are compared. */
    @Query(value = "{ '_id': { '$ne': ?0 }, '$or': [ { 'storageKey': ?1 }, { 'path': { '$regex': ?2, '$options': 'i' } } ] }",
            exists = true)
    boolean existsAnotherWithFile(ObjectId id, String storageKey, String pathEndingWithKey);

    boolean existsByIdAndStatusNot(ObjectId id, RecordingStatus status);
}
