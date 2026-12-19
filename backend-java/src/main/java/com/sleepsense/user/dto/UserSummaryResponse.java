package com.sleepsense.user.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Shape returned by {@code /user/register} and {@code /user/login}. Legacy
 * Mongoose returned file references as hex strings here (not populated
 * documents), so this DTO mirrors that contract.
 */
public record UserSummaryResponse(
        @JsonProperty("_id") String id,
        String name,
        String email,
        List<String> files) {
}
