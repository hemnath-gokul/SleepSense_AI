package com.sleepsense.common.web;

import java.security.Principal;

import com.sleepsense.common.error.ApiException;
import org.springframework.http.HttpStatus;

/**
 * Identity checks for the legacy routes that still accept a client-supplied
 * user id. When legacy authentication is required, the id must match the JWT
 * subject so one user cannot read or delete another user's recordings.
 */
public final class LegacyAccess {

    private LegacyAccess() {
    }

    public static void requireSameUser(Principal principal, String userId) {
        if (principal == null || userId == null || userId.isBlank()
                || !principal.getName().equals(userId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Forbidden");
        }
    }
}
