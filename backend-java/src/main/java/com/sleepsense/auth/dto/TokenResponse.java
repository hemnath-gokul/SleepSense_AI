package com.sleepsense.auth.dto;

public record TokenResponse(
        String token,
        String tokenType,
        long expiresIn,
        TokenUserResponse user) {
}
