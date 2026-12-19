package com.sleepsense.user.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.sleepsense.files.dto.FileResponse;

/**
 * Shape returned by {@code /user/getUser}, where legacy Mongoose populated the
 * file references into full documents.
 */
public record UserProfileResponse(
        @JsonProperty("_id") String id,
        String name,
        String email,
        List<FileResponse> files) {
}
