package com.sleepsense.files;

/**
 * A recording on disk.
 *
 * @param storageKey random name that identifies the file without revealing where it is
 * @param path       absolute server path, for internal use only
 */
public record StoredUpload(String storageKey, String path) {
}
