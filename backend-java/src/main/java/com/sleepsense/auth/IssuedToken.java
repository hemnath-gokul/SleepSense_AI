package com.sleepsense.auth;

/**
 * A freshly minted access token plus its lifetime for OAuth2-style
 * {@code expires_in} responses.
 */
public record IssuedToken(String token, long expiresInSeconds) {
}
