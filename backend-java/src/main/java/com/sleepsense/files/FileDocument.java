package com.sleepsense.files;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Mirrors the legacy Mongoose {@code files} collection, including the
 * {@code createdAt}/{@code updatedAt} timestamps used by the recordings UI.
 *
 * <p>Records saved before ownership existed have no owner or status, and are
 * not served until they are reviewed.</p>
 */
@Document(collection = "files")
@CompoundIndex(name = "owner_status_created", def = "{'ownerId': 1, 'status': 1, 'createdAt': 1}")
public class FileDocument {

    @Id
    private ObjectId id;
    private ObjectId ownerId;

    private RecordingStatus status;

    private String storageKey;

    /** Absolute server path. Never sent to a client. */
    private String path;
    private String report;
    private List<Integer> predictions = new ArrayList<>();
    private String sleepRating;

    /** Set when the owner asks for deletion or an unsaved upload expires; nothing else may be removed. */
    private Instant deletionRequestedAt;
    /** True when the deletion came from an unsaved upload expiring. */
    private Boolean expiredUpload;
    /** Automatic retries so far, so a deletion that cannot finish is not retried forever. */
    private Integer deletionAttempts;

    @CreatedDate
    private Instant createdAt;
    @LastModifiedDate
    private Instant updatedAt;

    public ObjectId getId() {
        return id;
    }

    public void setId(ObjectId id) {
        this.id = id;
    }

    public ObjectId getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(ObjectId ownerId) {
        this.ownerId = ownerId;
    }

    public RecordingStatus getStatus() {
        return status;
    }

    public void setStatus(RecordingStatus status) {
        this.status = status;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public void setStorageKey(String storageKey) {
        this.storageKey = storageKey;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public String getReport() {
        return report;
    }

    public void setReport(String report) {
        this.report = report;
    }

    public List<Integer> getPredictions() {
        return predictions;
    }

    public void setPredictions(List<Integer> predictions) {
        this.predictions = predictions;
    }

    public String getSleepRating() {
        return sleepRating;
    }

    public void setSleepRating(String sleepRating) {
        this.sleepRating = sleepRating;
    }

    public Instant getDeletionRequestedAt() {
        return deletionRequestedAt;
    }

    public void setDeletionRequestedAt(Instant deletionRequestedAt) {
        this.deletionRequestedAt = deletionRequestedAt;
    }

    public Boolean getExpiredUpload() {
        return expiredUpload;
    }

    public void setExpiredUpload(Boolean expiredUpload) {
        this.expiredUpload = expiredUpload;
    }

    public Integer getDeletionAttempts() {
        return deletionAttempts;
    }

    public void setDeletionAttempts(Integer deletionAttempts) {
        this.deletionAttempts = deletionAttempts;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
