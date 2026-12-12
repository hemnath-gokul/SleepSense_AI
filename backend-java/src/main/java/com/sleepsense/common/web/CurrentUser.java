package com.sleepsense.common.web;

import java.security.Principal;

import com.sleepsense.common.error.ApiException;
import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;

/** The verified token subject is the only source of a caller's identity. */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static ObjectId id(Principal principal) {
        if (principal == null || principal.getName() == null || !ObjectId.isValid(principal.getName())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
        return new ObjectId(principal.getName());
    }

    /**
     * For routes whose body still carries a user id. The id is never used to
     * select data; one that names someone else is answered as not found.
     */
    public static ObjectId id(Principal principal, String claimedUserId, String notFoundMessage) {
        ObjectId id = id(principal);
        if (claimedUserId != null && !claimedUserId.isBlank() && !id.toHexString().equalsIgnoreCase(claimedUserId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, notFoundMessage);
        }
        return id;
    }
}
