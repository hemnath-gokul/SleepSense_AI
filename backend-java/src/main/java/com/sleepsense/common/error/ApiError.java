package com.sleepsense.common.error;

import java.time.Instant;

import com.sleepsense.common.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;

/**
 * Uniform error payload. Legacy clients read {@code message}; the remaining
 * fields are additive diagnostics and never contain secrets.
 */
public record ApiError(
        String message,
        int status,
        String path,
        String requestId,
        Instant timestamp) {

    public static ApiError of(HttpStatus status, String message, HttpServletRequest request) {
        Object requestId = request.getAttribute(RequestIdFilter.ATTRIBUTE);
        return new ApiError(
                message,
                status.value(),
                request.getRequestURI(),
                requestId == null ? null : requestId.toString(),
                Instant.now());
    }
}
