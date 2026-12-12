package com.sleepsense.files.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record UploadResponse(@JsonProperty("file_path") String filePath, String url) {
}
