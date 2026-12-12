package com.sleepsense.files;

import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.error.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class UploadControllerTest {

    @TempDir
    Path uploadDirectory;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties(
                new AppProperties.Cors("*"),
                new AppProperties.Uploads(uploadDirectory.toString()),
                new AppProperties.Security("", false),
                new AppProperties.RateLimit(10, 1, 20));
        UploadService uploadService = new UploadService(properties);
        mockMvc = MockMvcBuilders.standaloneSetup(new UploadController(uploadService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void uploadReturnsAbsolutePathAndPublicUrl() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "night-042.PT", "application/octet-stream", new byte[]{1, 2, 3, 4});

        mockMvc.perform(multipart("/upload").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.file_path").isNotEmpty())
                .andExpect(jsonPath("$.url", matchesPattern("/uploads/\\d+\\.PT")));

        try (Stream<Path> stored = Files.list(uploadDirectory)) {
            List<Path> entries = stored.toList();
            assertEquals(1, entries.size());
            assertTrue(Files.exists(entries.get(0)));
        }
    }

    @Test
    void uploadWithoutFileReturns400() throws Exception {
        mockMvc.perform(multipart("/upload"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("No file uploaded"));
    }
}
