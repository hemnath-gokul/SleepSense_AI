package com.sleepsense.user;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.sleepsense.common.error.ApiException;
import com.sleepsense.common.error.GlobalExceptionHandler;
import com.sleepsense.files.dto.FileResponse;
import com.sleepsense.user.dto.AuthResponse;
import com.sleepsense.user.dto.GetUserResponse;
import com.sleepsense.user.dto.LoginRequest;
import com.sleepsense.user.dto.RegisterRequest;
import com.sleepsense.user.dto.UserProfileResponse;
import com.sleepsense.user.dto.UserSummaryResponse;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class UserControllerTest {

    private static final String USER_ID = "507f1f77bcf86cd799439011";

    private UserService userService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new UserController(userService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void registerReturns201WithLegacyShape() throws Exception {
        UserSummaryResponse user = new UserSummaryResponse(USER_ID, "Ada", "ada@example.com", List.of());
        when(userService.register(any())).thenReturn(new AuthResponse("User registered successfully", user));

        mockMvc.perform(post("/user/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Ada","email":"ada@example.com","password":"secret"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message").value("User registered successfully"))
                .andExpect(jsonPath("$.user._id").value(USER_ID))
                .andExpect(jsonPath("$.user.name").value("Ada"))
                .andExpect(jsonPath("$.user.email").value("ada@example.com"))
                .andExpect(jsonPath("$.user.files").isArray());

        verify(userService).register(new RegisterRequest("Ada", "ada@example.com", "secret"));
    }

    @Test
    void duplicateRegisterReturns400WithLegacyMessage() throws Exception {
        when(userService.register(any()))
                .thenThrow(new ApiException(HttpStatus.BAD_REQUEST, "User already exists"));

        mockMvc.perform(post("/user/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Ada","email":"ada@example.com","password":"secret"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("User already exists"));
    }

    @Test
    void loginReturns200WithLegacyShape() throws Exception {
        UserSummaryResponse user = new UserSummaryResponse(USER_ID, "Ada", "ada@example.com", List.of());
        when(userService.login(any())).thenReturn(new AuthResponse("Login successful", user));

        mockMvc.perform(post("/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"ada@example.com","password":"secret"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Login successful"))
                .andExpect(jsonPath("$.user._id").value(USER_ID));

        verify(userService).login(new LoginRequest("ada@example.com", "secret"));
    }

    @Test
    void badLoginReturns400WithLegacyMessage() throws Exception {
        when(userService.login(any()))
                .thenThrow(new ApiException(HttpStatus.BAD_REQUEST, "Invalid credentials"));

        mockMvc.perform(post("/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"ada@example.com","password":"wrong"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid credentials"));
    }

    @Test
    void getUserReturnsPopulatedFiles() throws Exception {
        FileResponse file = new FileResponse(
                "507f1f77bcf86cd799439012",
                "/uploads/night.pt",
                "Report",
                List.of(0, 1, 2),
                "3.2",
                null,
                null);
        UserProfileResponse profile = new UserProfileResponse(
                USER_ID, "Ada", "ada@example.com", List.of(file));
        when(userService.getUser(new ObjectId(USER_ID))).thenReturn(new GetUserResponse(profile));

        mockMvc.perform(post("/user/getUser")
                        .principal(new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userID":"%s"}
                                """.formatted(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user._id").value(USER_ID))
                .andExpect(jsonPath("$.user.files[0]._id").value("507f1f77bcf86cd799439012"))
                .andExpect(jsonPath("$.user.files[0].path").value("/uploads/night.pt"))
                .andExpect(jsonPath("$.user.files[0].predictions.length()").value(3));
    }

    @Test
    void getUserReturns404WhenServiceCannotFindUser() throws Exception {
        when(userService.getUser(new ObjectId(USER_ID)))
                .thenThrow(new ApiException(HttpStatus.NOT_FOUND, "User not found"));

        mockMvc.perform(post("/user/getUser")
                        .principal(new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userID":"%s"}
                                """.formatted(USER_ID)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("User not found"));
    }
}
