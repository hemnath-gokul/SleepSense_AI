package com.sleepsense.files;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.Principal;
import java.time.Instant;
import java.util.List;

import com.sleepsense.common.error.ApiException;
import com.sleepsense.common.error.GlobalExceptionHandler;
import com.sleepsense.files.dto.CreateFileRequest;
import com.sleepsense.files.dto.CreateFileResponse;
import com.sleepsense.files.dto.DeleteFileRequest;
import com.sleepsense.files.dto.FileResponse;
import com.sleepsense.common.dto.MessageResponse;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class FileControllerTest {

    private static final String USER_ID = "507f1f77bcf86cd799439011";
    private static final String FILE_ID = "507f1f77bcf86cd799439012";

    private static final Principal OWNER = new UsernamePasswordAuthenticationToken(USER_ID, null, List.of());

    private FileService fileService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        fileService = mock(FileService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new FileController(fileService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void createReturns201WithLegacyShape() throws Exception {
        FileResponse file = new FileResponse(
                FILE_ID,
                "/uploads/night.pt",
                "Report",
                List.of(),
                "3.2",
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-01T00:00:00Z"));
        when(fileService.create(any(), any()))
                .thenReturn(new CreateFileResponse("File uploaded successfully", file));

        mockMvc.perform(post("/files/create")
                        .principal(OWNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userId":"%s","path":"/uploads/night.pt","report":"Report","sleepRating":"3.2"}
                                """.formatted(USER_ID)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message").value("File uploaded successfully"))
                .andExpect(jsonPath("$.file._id").value(FILE_ID))
                .andExpect(jsonPath("$.file.path").value("/uploads/night.pt"))
                .andExpect(jsonPath("$.file.predictions").isArray());
    }

    @Test
    void createReturns400WhenFieldsMissing() throws Exception {
        when(fileService.create(any(), any()))
                .thenThrow(new ApiException(HttpStatus.BAD_REQUEST, "All fields are required"));

        mockMvc.perform(post("/files/create")
                        .principal(OWNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userId":"%s","path":"","report":""}
                                """.formatted(USER_ID)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("All fields are required"));
    }

    @Test
    void deleteReturns200WithLegacyMessage() throws Exception {
        when(fileService.delete(new ObjectId(USER_ID), new DeleteFileRequest(USER_ID, FILE_ID)))
                .thenReturn(new MessageResponse("File deleted successfully"));

        mockMvc.perform(post("/files/delete")
                        .principal(OWNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userId":"%s","fileId":"%s"}
                                """.formatted(USER_ID, FILE_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("File deleted successfully"));
    }

    @Test
    void deleteReturns404WhenFileMissing() throws Exception {
        when(fileService.delete(any(), any()))
                .thenThrow(new ApiException(HttpStatus.NOT_FOUND, "File not found"));

        mockMvc.perform(post("/files/delete")
                        .principal(OWNER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userId":"%s","fileId":"%s"}
                                """.formatted(USER_ID, FILE_ID)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("File not found"));
    }
}
