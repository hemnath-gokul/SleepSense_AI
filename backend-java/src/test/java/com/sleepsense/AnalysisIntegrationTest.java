package com.sleepsense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sleepsense.analysis.AnalysisRepository;
import com.sleepsense.files.FileDocument;
import com.sleepsense.files.FileRepository;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * End-to-end v1 contract: JWT issuance, the owner-scoped history, the lazy
 * legacy backfill, and cross-user isolation. Skipped automatically without
 * Docker; CI runs it.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AnalysisIntegrationTest {

    private static final String PASSWORD = "secret123";
    private static final Path UPLOAD_DIRECTORY = createUploadDirectory();

    @Container
    @ServiceConnection
    static MongoDBContainer mongo = new MongoDBContainer("mongo:7.0");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository users;

    @Autowired
    private FileRepository files;

    @Autowired
    private AnalysisRepository analyses;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.uploads.dir", UPLOAD_DIRECTORY::toString);
        registry.add("app.rate-limit.auth-capacity", () -> "1000");
        registry.add("app.rate-limit.upload-capacity", () -> "1000");
        registry.add("app.security.jwt-secret", () -> "integration-test-secret-that-is-long-enough");
        registry.add("app.analysis.backfill-on-startup", () -> "false");
    }

    @Test
    void guardsHistoryAndBackfillsLegacyRecordings() throws Exception {
        String email = uniqueEmail("owner");
        String userId = register(email);
        seedLegacyRecording(userId);

        mockMvc.perform(get("/api/v1/analyses"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Unauthorized"));

        String token = token(email);

        MvcResult list = mockMvc.perform(get("/api/v1/analyses")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].fileName").value("night.pt"))
                .andExpect(jsonPath("$.content[0].totalEpochs").value(5))
                .andExpect(jsonPath("$.content[0].source").value("legacy-backfill"))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andReturn();

        String analysisId = body(list).at("/content/0/id").asText();

        mockMvc.perform(get("/api/v1/analyses/" + analysisId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.predictions.length()").value(5))
                .andExpect(jsonPath("$.labeledPredictions[0].Label").value("Wake"))
                .andExpect(jsonPath("$.metrics.totalDurationSeconds").value(150))
                .andExpect(jsonPath("$.modelVersion").value("legacy"));

        // A second list must not duplicate the backfilled document.
        mockMvc.perform(get("/api/v1/analyses").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        assertEquals(1, analyses.count());

        String otherEmail = uniqueEmail("other");
        register(otherEmail);
        String otherToken = token(otherEmail);

        mockMvc.perform(get("/api/v1/analyses")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        mockMvc.perform(get("/api/v1/analyses/" + analysisId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Analysis not found"));

        mockMvc.perform(get("/api/v1/analyses")
                        .header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/analyses?page=-1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("page must be >= 0"));

        mockMvc.perform(get("/api/v1/analyses?size=500")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("size must be between 1 and 100"));
    }

    @Test
    void tokenEndpointRejectsBadCredentialsWithLegacyMessage() throws Exception {
        String email = uniqueEmail("bad-credentials");
        register(email);

        mockMvc.perform(post("/api/v1/auth/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "wrong"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid credentials"));
    }

    private String register(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/user/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "name", "Integration User",
                                "email", email,
                                "password", PASSWORD))))
                .andExpect(status().isCreated())
                .andReturn();
        return body(result).at("/user/_id").asText();
    }

    private String token(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.expiresIn").isNumber())
                .andReturn();
        return body(result).at("/token").asText();
    }

    private void seedLegacyRecording(String userId) {
        FileDocument recording = new FileDocument();
        recording.setPath("/app/uploads/night.pt");
        recording.setReport("Legacy report");
        recording.setPredictions(List.of(0, 2, 2, 3, 4));
        recording.setSleepRating("7.5");
        FileDocument saved = files.save(recording);

        UserDocument user = users.findById(new ObjectId(userId)).orElseThrow();
        user.setFiles(new ArrayList<>(List.of(saved.getId())));
        users.save(user);
    }

    private JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@example.com";
    }

    private static Path createUploadDirectory() {
        try {
            return Files.createTempDirectory("sleepsense-analysis-it-");
        } catch (IOException error) {
            throw new IllegalStateException("Could not create test upload directory", error);
        }
    }
}
