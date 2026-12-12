package com.sleepsense.files;

/**
 * Lifecycle of a recording. Only {@link #ACTIVE} recordings with an owner are
 * ever served; a record with no status predates ownership and is not served.
 */
public enum RecordingStatus {
    /** Uploaded by its owner but not yet saved with a report. */
    PENDING,
    ACTIVE,
    /** Ownership could not be established. Kept, never served. */
    QUARANTINED,
    /** Its owner asked for deletion, or it expired unsaved. Hidden, and removed by {@link RecordingDeletionService}. */
    DELETING
}
