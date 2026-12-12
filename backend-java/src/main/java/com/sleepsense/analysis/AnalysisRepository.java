package com.sleepsense.analysis;

import java.util.Optional;

import org.bson.types.ObjectId;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface AnalysisRepository extends MongoRepository<AnalysisDocument, ObjectId> {

    Page<AnalysisDocument> findByUserId(ObjectId userId, Pageable pageable);

    Optional<AnalysisDocument> findByIdAndUserId(ObjectId id, ObjectId userId);

    Optional<AnalysisDocument> findByUserIdAndRecordingId(ObjectId userId, ObjectId recordingId);

    boolean existsByUserIdAndRecordingId(ObjectId userId, ObjectId recordingId);
}
