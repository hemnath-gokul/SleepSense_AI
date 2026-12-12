package com.sleepsense.common.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.security.Principal;
import java.util.List;

import com.sleepsense.common.error.ApiException;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

class CurrentUserTest {

    private static final ObjectId USER = new ObjectId();

    @Test
    void identityComesFromTheToken() {
        assertEquals(USER, CurrentUser.id(principal(USER.toHexString())));
        assertEquals(USER, CurrentUser.id(principal(USER.toHexString()), null, "x"));
        assertEquals(USER, CurrentUser.id(principal(USER.toHexString()), USER.toHexString(), "x"));
    }

    @Test
    void namingAnotherUserIsNotFound() {
        ApiException error = assertThrows(ApiException.class, () -> CurrentUser.id(
                principal(USER.toHexString()), new ObjectId().toHexString(), "File not found"));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        assertEquals("File not found", error.getMessage());
    }

    @Test
    void missingOrMalformedIdentityIsUnauthorized() {
        for (Principal principal : new Principal[]{null, principal("not-an-id")}) {
            ApiException error = assertThrows(ApiException.class,
                    () -> CurrentUser.id(principal, USER.toHexString(), "x"));
            assertEquals(HttpStatus.UNAUTHORIZED, error.getStatus());
        }
    }

    private static Principal principal(String name) {
        return new UsernamePasswordAuthenticationToken(name, null, List.of());
    }
}
