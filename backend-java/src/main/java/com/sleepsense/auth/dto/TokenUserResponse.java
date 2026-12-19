package com.sleepsense.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record TokenUserResponse(
        @JsonProperty("_id") String id,
        String name,
        String email) {
}
