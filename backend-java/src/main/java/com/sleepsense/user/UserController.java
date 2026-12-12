package com.sleepsense.user;

import java.security.Principal;

import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.web.LegacyAccess;
import com.sleepsense.user.dto.AuthResponse;
import com.sleepsense.user.dto.GetUserRequest;
import com.sleepsense.user.dto.GetUserResponse;
import com.sleepsense.user.dto.LoginRequest;
import com.sleepsense.user.dto.RegisterRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/user")
public class UserController {

    private final UserService userService;
    private final AppProperties properties;

    /** Constructor used by standalone controller tests. */
    public UserController(UserService userService) {
        this(userService, null);
    }

    @Autowired
    public UserController(UserService userService, AppProperties properties) {
        this.userService = userService;
        this.properties = properties;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@RequestBody(required = false) RegisterRequest request) {
        AuthResponse response = userService.register(request == null
                ? new RegisterRequest(null, null, null)
                : request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/login")
    public AuthResponse login(@RequestBody(required = false) LoginRequest request) {
        return userService.login(request == null ? new LoginRequest(null, null) : request);
    }

    @PostMapping("/getUser")
    public GetUserResponse getUser(@RequestBody(required = false) GetUserRequest request,
                                   Principal principal) {
        GetUserRequest body = request == null ? new GetUserRequest(null) : request;
        if (legacyAuthRequired()) {
            LegacyAccess.requireSameUser(principal, body.userID());
        }
        return userService.getUser(body.userID());
    }

    private boolean legacyAuthRequired() {
        return properties != null && properties.security().legacyAuthRequired();
    }
}
