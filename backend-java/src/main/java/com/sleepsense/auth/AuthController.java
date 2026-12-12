package com.sleepsense.auth;

import com.sleepsense.auth.dto.TokenResponse;
import com.sleepsense.auth.dto.TokenUserResponse;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserService;
import com.sleepsense.user.dto.LoginRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Token issuance for the protected v1 API. The legacy {@code /user/login} route
 * is untouched so the existing frontend keeps its exact response contract.
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication", description = "JWT issuance for the v1 API")
public class AuthController {

    private final UserService userService;
    private final JwtTokenService tokenService;

    public AuthController(UserService userService, JwtTokenService tokenService) {
        this.userService = userService;
        this.tokenService = tokenService;
    }

    @PostMapping("/token")
    @Operation(summary = "Exchange email/password for a bearer token")
    public TokenResponse token(@RequestBody(required = false) LoginRequest request) {
        LoginRequest credentials = request == null
                ? new LoginRequest(null, null)
                : request;
        UserDocument user = userService.authenticate(credentials);
        IssuedToken issued = tokenService.issue(user);
        return new TokenResponse(
                issued.token(),
                "Bearer",
                issued.expiresInSeconds(),
                new TokenUserResponse(
                        user.getId().toHexString(),
                        user.getName(),
                        user.getEmail()));
    }
}
