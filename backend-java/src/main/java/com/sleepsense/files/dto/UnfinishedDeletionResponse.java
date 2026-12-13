package com.sleepsense.files.dto;

import java.time.Instant;

import com.sleepsense.files.FileDocument;

/** A hidden recording whose deletion must be sent again. Its content is already erased or private. */
public record UnfinishedDeletionResponse(String id, Instant createdAt, Instant deletionRequestedAt) {

    public static UnfinishedDeletionResponse from(FileDocument recording) {
        return new UnfinishedDeletionResponse(recording.getId().toHexString(),
                recording.getCreatedAt(), recording.getDeletionRequestedAt());
    }
}
