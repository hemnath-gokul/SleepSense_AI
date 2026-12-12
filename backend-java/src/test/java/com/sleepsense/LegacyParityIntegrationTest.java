package com.sleepsense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sleepsense.auth.PasswordService;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * End-to-end parity check against a real MongoDB. Skipped automatically when
 * Docker is unavailable (local machines without the daemon); it runs in CI.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class LegacyParityIntegrationTest {

    private static final Path UPLOAD_DIRECTORY = createUploadDirectory();

    @Container
    @ServiceConnection
    static MongoDBContainer mongo = new MongoDBContainer("mongo:7.0");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.uploads.dir", UPLOAD_DIRECTORY::toString);
        registry.add("app.rate-limit.auth-capacity", () -> "1000");
        registry.add("app.rate-limit.upload-capacity", () -> "1000");
    }

    @Test
    void legacyFlowMatchesNodeContract() throws Exception {
        String email = "integration-" + UUID.randomUUID() + "@example.com";
        String credentials = json(Map.of(
                "name", "Integration User",
                "email", email,
                "password", "secret123"));

        MvcResult register = mockMvc.perform(post("/user/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message").value("User registered successfully"))
                .andExpect(jsonPath("$.user.files").isArray())
                .andReturn();

        String userId = body(register).at("/user/_id").asText();
        assertFalse(userId.isBlank());

        UserDocument stored = userRepository.findByEmail(email).orElseThrow();
        assertTrue(PasswordService.isBcrypt(stored.getPassword()));

        mockMvc.perform(post("/user/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("User already exists"));

        mockMvc.perform(post("/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "secret123"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Login successful"))
                .andExpect(jsonPath("$.user._id").value(userId));

        mockMvc.perform(post("/user/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "wrong"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid credentials"));

        mockMvc.perform(post("/user/getUser")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userID", userId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.files.length()").value(0));

        MockMultipartFile file = new MockMultipartFile(
                "file", "night-042.pt", "application/octet-stream", new byte[]{1, 2, 3, 4});
        MvcResult uploadResult = mockMvc.perform(multipart("/upload").file(file))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode upload = body(uploadResult);
        String filePath = upload.get("file_path").asText();
        String url = upload.get("url").asText();
        assertTrue(Files.exists(Path.of(filePath)));
        assertTrue(url.startsWith("/uploads/"));

        mockMvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(content().bytes(new byte[]{1, 2, 3, 4}));

        MvcResult createResult = mockMvc.perform(post("/files/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "userId", userId,
                                "path", filePath,
                                "report", "Integration report",
                                "sleepRating", "3.2"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message").value("File uploaded successfully"))
                .andExpect(jsonPath("$.file.predictions").isArray())
                .andReturn();

        JsonNode createdFile = body(createResult).get("file");
        String fileId = createdFile.get("_id").asText();
        assertFalse(fileId.isBlank());
        assertFalse(createdFile.get("createdAt").asText().isBlank());
        Instant.parse(createdFile.get("createdAt").asText());
        Instant.parse(createdFile.get("updatedAt").asText());

        mockMvc.perform(post("/user/getUser")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userID", userId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.files.length()").value(1))
                .andExpect(jsonPath("$.user.files[0]._id").value(fileId))
                .andExpect(jsonPath("$.user.files[0].path").value(filePath));

        mockMvc.perform(post("/files/delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userId", userId, "fileId", fileId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("File deleted successfully"));

        mockMvc.perform(post("/user/getUser")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userID", userId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.files.length()").value(0));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Request-Id"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.db").value("connected"));

        mockMvc.perform(options("/user/login")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().exists("Access-Control-Allow-Origin"));

        assertEquals(1, userRepository.count());
    }

    private JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private static Path createUploadDirectory() {
        try {
            return Files.createTempDirectory("sleepsense-it-uploads-");
        } catch (IOException error) {
            throw new IllegalStateException("Could not create test upload directory", error);
        }
    }
}
