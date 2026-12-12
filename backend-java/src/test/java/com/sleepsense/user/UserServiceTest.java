package com.sleepsense.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.sleepsense.auth.PasswordService;
import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.error.ApiException;
import com.sleepsense.files.FileService;
import com.sleepsense.files.dto.FileResponse;
import com.sleepsense.user.dto.AuthResponse;
import com.sleepsense.user.dto.GetUserResponse;
import com.sleepsense.user.dto.LoginRequest;
import com.sleepsense.user.dto.RegisterRequest;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class UserServiceTest {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);

    private UserRepository users;
    private FileService fileService;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        fileService = mock(FileService.class);
        when(users.save(any(UserDocument.class))).thenAnswer(invocation -> {
            UserDocument user = invocation.getArgument(0);
            if (user.getId() == null) {
                user.setId(new ObjectId());
            }
            return user;
        });
    }

    @Test
    void registerHashesPasswordAndReturnsLegacySummary() {
        when(users.findByEmail("ada@example.com")).thenReturn(Optional.empty());

        AuthResponse response = service(false).register(
                new RegisterRequest("Ada", "ada@example.com", "secret"));

        assertEquals("User registered successfully", response.message());
        assertFalse(response.user().id().isBlank());
        assertTrue(response.user().files().isEmpty());

        ArgumentCaptor<UserDocument> saved = ArgumentCaptor.forClass(UserDocument.class);
        verify(users).save(saved.capture());
        assertTrue(PasswordService.isBcrypt(saved.getValue().getPassword()));
        assertTrue(encoder.matches("secret", saved.getValue().getPassword()));
    }

    @Test
    void registerRejectsDuplicateEmail() {
        UserDocument existing = user("ada@example.com", "secret");
        when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(existing));

        ApiException error = assertThrows(ApiException.class, () -> service(false)
                .register(new RegisterRequest("Ada", "ada@example.com", "secret")));

        assertEquals("User already exists", error.getMessage());
        verify(users, never()).save(any());
    }

    @Test
    void loginAcceptsLegacyPlaintextWithoutMigratingByDefault() {
        UserDocument existing = user("ada@example.com", "legacy");
        when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(existing));

        AuthResponse response = service(false).login(new LoginRequest("ada@example.com", "legacy"));

        assertEquals("Login successful", response.message());
        verify(users, never()).save(any());
    }

    @Test
    void loginMigratesPlaintextWhenFlagEnabled() {
        UserDocument existing = user("ada@example.com", "legacy");
        when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(existing));

        service(true).login(new LoginRequest("ada@example.com", "legacy"));

        ArgumentCaptor<String> saved = ArgumentCaptor.forClass(String.class);
        verify(users).updatePassword(eq(existing.getId()), saved.capture());
        verify(users, never()).save(any());
        assertTrue(PasswordService.isBcrypt(saved.getValue()));
        assertTrue(encoder.matches("legacy", saved.getValue()));
    }

    @Test
    void loginRejectsWrongPassword() {
        UserDocument existing = user("ada@example.com", encoder.encode("secret"));
        when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(existing));

        ApiException error = assertThrows(ApiException.class,
                () -> service(false).login(new LoginRequest("ada@example.com", "wrong")));

        assertEquals("Invalid credentials", error.getMessage());
    }

    @Test
    void loginListsOnlyOwnedRecordings() {
        UserDocument existing = user("ada@example.com", encoder.encode("secret"));
        existing.setFiles(new ArrayList<>(List.of(new ObjectId())));
        when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(existing));
        when(fileService.idsFor(existing.getId())).thenReturn(List.of("owned"));

        AuthResponse response = service(false).login(new LoginRequest("ada@example.com", "secret"));

        assertEquals(List.of("owned"), response.user().files());
    }

    @Test
    void getUserReturnsOnlyOwnedRecordings() {
        UserDocument existing = user("ada@example.com", "secret");
        ObjectId firstId = new ObjectId("507f1f77bcf86cd799439012");
        ObjectId secondId = new ObjectId("507f1f77bcf86cd799439013");
        existing.setFiles(new ArrayList<>(List.of(new ObjectId())));

        FileResponse first = file(firstId, "/uploads/first.pt");
        FileResponse second = file(secondId, "/uploads/second.pt");
        when(users.findById(existing.getId())).thenReturn(Optional.of(existing));
        when(fileService.listFor(existing.getId())).thenReturn(List.of(first, second));

        GetUserResponse response = service(false).getUser(existing.getId());

        assertEquals(2, response.user().files().size());
        assertEquals("/uploads/first.pt", response.user().files().get(0).path());
        assertEquals("/uploads/second.pt", response.user().files().get(1).path());
    }

    private UserService service(boolean migratePlaintext) {
        AppProperties properties = new AppProperties(
                new AppProperties.Cors("*"),
                new AppProperties.Uploads("uploads"),
                new AppProperties.Security("", migratePlaintext),
                new AppProperties.RateLimit(10, 1, 20));
        return new UserService(users, fileService, new PasswordService(encoder, properties));
    }

    private static UserDocument user(String email, String password) {
        UserDocument user = new UserDocument();
        user.setId(new ObjectId());
        user.setName("Ada");
        user.setEmail(email);
        user.setPassword(password);
        return user;
    }

    private static FileResponse file(ObjectId id, String path) {
        return new FileResponse(id.toHexString(), path, "Report", List.of(), "3.2", null, null);
    }
}
