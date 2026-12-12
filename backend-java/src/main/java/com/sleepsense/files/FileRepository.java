package com.sleepsense.files;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.bson.types.ObjectId;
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
}
