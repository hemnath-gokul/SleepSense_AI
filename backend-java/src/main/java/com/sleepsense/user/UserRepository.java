package com.sleepsense.user;

import java.util.Optional;

import org.bson.types.ObjectId;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.Update;

public interface UserRepository extends MongoRepository<UserDocument, ObjectId> {

    Optional<UserDocument> findByEmail(String email);

    // Single-field updates: saving a whole loaded user could undo a concurrent change.

    @Query("{ '_id': ?0 }")
    @Update("{ '$addToSet': { 'files': ?1 } }")
    long linkRecording(ObjectId id, ObjectId recordingId);

    @Query("{ '_id': ?0, 'files': ?1 }")
    @Update("{ '$pull': { 'files': ?1 } }")
    long unlinkRecording(ObjectId id, ObjectId recordingId);

    @Query("{ '_id': ?0 }")
    @Update("{ '$set': { 'password': ?1 } }")
    long updatePassword(ObjectId id, String password);

    @Query(value = "{ '_id': { '$ne': ?0 }, 'files': ?1 }", exists = true)
    boolean existsAnotherWithRecording(ObjectId id, ObjectId recordingId);
}
