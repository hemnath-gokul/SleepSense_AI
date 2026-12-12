package com.sleepsense.user;

import java.util.List;

import com.sleepsense.auth.PasswordService;
import com.sleepsense.common.error.ApiException;
import com.sleepsense.files.FileService;
import com.sleepsense.files.dto.FileResponse;
import com.sleepsense.user.dto.AuthResponse;
import com.sleepsense.user.dto.GetUserResponse;
import com.sleepsense.user.dto.LoginRequest;
import com.sleepsense.user.dto.RegisterRequest;
import com.sleepsense.user.dto.UserProfileResponse;
import com.sleepsense.user.dto.UserSummaryResponse;
import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class UserService {

    private final UserRepository users;
    private final FileService fileService;
    private final PasswordService passwords;

    public UserService(UserRepository users, FileService fileService, PasswordService passwords) {
        this.users = users;
        this.fileService = fileService;
        this.passwords = passwords;
    }

    public AuthResponse register(RegisterRequest request) {
        if (isMissing(request.name()) || isMissing(request.email()) || isMissing(request.password())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "All fields are required");
        }

        if (users.findByEmail(request.email()).isPresent()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "User already exists");
        }

        UserDocument user = new UserDocument();
        user.setName(request.name());
        user.setEmail(request.email());
        user.setPassword(passwords.encode(request.password()));

        UserDocument saved = users.save(user);
        return new AuthResponse("User registered successfully", summary(saved, List.of()));
    }

    public AuthResponse login(LoginRequest request) {
        UserDocument user = authenticate(request);
        return new AuthResponse("Login successful", summary(user, fileService.idsFor(user.getId())));
    }

    /**
     * Verifies credentials and returns the persisted user. Shared by the legacy
     * login response and the v1 token endpoint so both enforce the same policy,
     * including opt-in plaintext-to-BCrypt migration.
     */
    public UserDocument authenticate(LoginRequest request) {
        if (isMissing(request.email()) || isMissing(request.password())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Email and password are required");
        }

        UserDocument user = users.findByEmail(request.email())
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Invalid credentials"));

        if (!passwords.matches(request.password(), user.getPassword())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid credentials");
        }

        if (passwords.shouldMigrate(user.getPassword())) {
            user.setPassword(passwords.encode(request.password()));
            users.updatePassword(user.getId(), user.getPassword());
        }

        return user;
    }

    public GetUserResponse getUser(ObjectId id) {
        UserDocument user = users.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));
        List<FileResponse> files = fileService.listFor(id);
        UserProfileResponse profile = new UserProfileResponse(
                user.getId().toHexString(),
                user.getName(),
                user.getEmail(),
                files);
        return new GetUserResponse(profile);
    }

    private static UserSummaryResponse summary(UserDocument user, List<String> fileIds) {
        return new UserSummaryResponse(
                user.getId() == null ? null : user.getId().toHexString(),
                user.getName(),
                user.getEmail(),
                fileIds);
    }

    private static boolean isMissing(String value) {
        return value == null || value.isEmpty();
    }
}
