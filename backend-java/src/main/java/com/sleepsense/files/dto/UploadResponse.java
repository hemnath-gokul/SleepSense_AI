package com.sleepsense.files.dto;

/** The key the uploader passes to {@code /files/create} to save the recording. */
public record UploadResponse(String storageKey) {
}
