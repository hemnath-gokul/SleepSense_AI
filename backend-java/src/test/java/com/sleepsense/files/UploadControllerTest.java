package com.sleepsense.files;

import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.util.List;
import java.util.stream.Stream;

import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.error.GlobalExceptionHandler;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class UploadControllerTest {

    @TempDir
    Path uploadDirectory;

    private static final String USER_ID = "507f1f77bcf86cd799439011";
    private static final Principal OWNER = new UsernamePasswordAuthenticationToken(USER_ID, null, List.of());

    private final FileRepository files = mock(FileRepository.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties(
                new AppProperties.Cors("*"),
                new AppProperties.Uploads(uploadDirectory.toString()),
                new AppProperties.Security("", false),
                new AppProperties.RateLimit(10, 1, 20));
        UploadService uploadService = new UploadService(properties);
        mockMvc = MockMvcBuilders.standaloneSetup(new UploadController(
                        new FileService(files, mock(UserRepository.class), uploadService,
                                mock(RecordingDeletionService.class))))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void uploadReturnsOnlyARandomKeyAndRecordsTheOwner() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "night-042.PT", "application/octet-stream", new byte[]{1, 2, 3, 4});

        mockMvc.perform(multipart("/upload").file(file).principal(OWNER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.storageKey", matchesPattern("[0-9a-f-]{36}\\.PT")))
                .andExpect(jsonPath("$.file_path").doesNotExist())
                .andExpect(jsonPath("$.url").doesNotExist());

        ArgumentCaptor<FileDocument> saved = ArgumentCaptor.forClass(FileDocument.class);
        verify(files).save(saved.capture());
        assertEquals(new ObjectId(USER_ID), saved.getValue().getOwnerId());
        assertEquals(RecordingStatus.PENDING, saved.getValue().getStatus());

        try (Stream<Path> stored = Files.list(uploadDirectory)) {
            List<Path> entries = stored.toList();
            assertEquals(1, entries.size());
            assertTrue(Files.exists(entries.get(0)));
        }
    }

    @Test
    void uploadWithoutFileReturns400() throws Exception {
        mockMvc.perform(multipart("/upload").principal(OWNER))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("No file uploaded"));
    }

    @Test
    void uploadWithoutIdentityStoresNothing() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "night.npy", "application/octet-stream", new byte[]{1});

        mockMvc.perform(multipart("/upload").file(file)).andExpect(status().isUnauthorized());

        verify(files, never()).save(any());
        try (Stream<Path> stored = Files.list(uploadDirectory)) {
            assertEquals(0, stored.count());
        }
    }
}
