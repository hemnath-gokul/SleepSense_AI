package com.sleepsense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sleepsense.analysis.AnalysisBackfillRunner;
import com.sleepsense.analysis.AnalysisDocument;
import com.sleepsense.analysis.AnalysisRepository;
import com.sleepsense.files.DeletionRecoveryJob;
import com.sleepsense.files.FileDocument;
import com.sleepsense.files.FileRepository;
import com.sleepsense.files.RecordingStatus;
import com.sleepsense.files.UnsavedUploadCleanupJob;
import com.sleepsense.migration.OwnershipMigration;
import com.sleepsense.support.SampleRecording;
import com.sleepsense.support.TestMongo;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * User A owns a recording and User B tries every route to reach it. Uses the
 * real security chain and default settings against a disposable database.
 */
@EnabledIf("com.sleepsense.support.TestMongo#available")
@SpringBootTest
@AutoConfigureMockMvc
class RecordingOwnershipIntegrationTest {

    /** Text that would break the save if it were ever parsed as part of the query. */
    private static final String REPORT = "It's \"fine\"\n}} ?0 :#{1+1} $set \\ 45%";
    private static final Path UPLOADS = temporaryDirectory();

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private ApplicationContext context;
    @Autowired private MongoTemplate mongo;
    @Autowired private UserRepository users;
    @Autowired private FileRepository files;
    @Autowired private AnalysisRepository analyses;

    private Account alice;
    private Account bob;

    private record Account(String id, String email, String bearer) {
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestMongo.register(registry);
        registry.add("app.uploads.dir", UPLOADS::toString);
        registry.add("app.rate-limit.auth-capacity", () -> "0");
        registry.add("app.rate-limit.upload-capacity", () -> "0");
        registry.add("app.security.jwt-secret", () -> "integration-test-secret-that-is-long-enough");
    }

    @BeforeEach
    void accounts() throws Exception {
        alice = account("alice");
        bob = account("bob");
    }

    @Test
    void protectedRoutesNeedAToken() throws Exception {
        String id = new ObjectId().toHexString();
        mvc.perform(multipart("/upload").file(SampleRecording.npy())).andExpect(status().isUnauthorized());
        for (String route : List.of("/files/create", "/files/delete", "/user/getUser")) {
            mvc.perform(post(route).contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("userId", alice.id(), "userID", alice.id(), "fileId", id))))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post(route).header("Authorization", "Bearer forged")
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized());
        }
        for (String route : List.of("/uploads/any.npy", "/api/v1/analyses", "/api/v1/analyses/" + id,
                "/api/v1/recordings/" + id + "/file", "/api/v1/recordings/unfinished-deletions")) {
            mvc.perform(get(route)).andExpect(status().isUnauthorized());
        }
        mvc.perform(get("/health")).andExpect(status().isOk());
    }

    @Test
    void theOwnerCanSaveReadAndDeleteARecording() throws Exception {
        String key = upload(alice);
        assertEquals(0, recordingsOf(alice).size(), "an unsaved upload is not listed");
        String id = save(alice, key);

        assertEquals(List.of(id), recordingsOf(alice));
        ask(alice, "/user/getUser", Map.of())
                .andExpect(jsonPath("$.user.files[0].path").value(key))
                .andExpect(jsonPath("$.user.files[0].report").value(REPORT));
        mvc.perform(get("/api/v1/analyses").header("Authorization", alice.bearer()))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].filePath").value(key));

        ask(alice, "/files/delete", Map.of("userId", alice.id(), "fileId", id)).andExpect(status().isOk());
        assertEquals(List.of(), recordingsOf(alice));
        ask(alice, "/files/delete", Map.of("fileId", id)).andExpect(status().isNotFound());
        download(alice, id).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/analyses").header("Authorization", alice.bearer()))
                .andExpect(jsonPath("$.totalElements").value(0));
        assertFalse(Files.exists(UPLOADS.resolve(key)));
        assertFalse(files.existsById(new ObjectId(id)));
        assertEquals(List.of(), users.findById(new ObjectId(alice.id())).orElseThrow().getFiles());
    }

    @Test
    void anotherUserCannotReachARecording() throws Exception {
        String key = upload(alice);
        String id = save(alice, key);
        String analysis = analysisOf(alice);

        ask(bob, "/user/getUser", Map.of("userID", alice.id())).andExpect(status().isNotFound());
        assertEquals(List.of(), recordingsOf(bob));
        mvc.perform(get("/api/v1/analyses").header("Authorization", bob.bearer()))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/v1/analyses/" + analysis).header("Authorization", bob.bearer()))
                .andExpect(status().isNotFound());
        download(bob, id).andExpect(status().isNotFound());
        ask(bob, "/files/delete", Map.of("fileId", id)).andExpect(status().isNotFound());
        ask(bob, "/files/delete", Map.of("userId", bob.id(), "fileId", id)).andExpect(status().isNotFound());
        ask(bob, "/files/delete", Map.of("userId", alice.id(), "fileId", id)).andExpect(status().isNotFound());

        assertEquals(List.of(id), recordingsOf(alice));
        assertTrue(Files.exists(UPLOADS.resolve(key)));
    }

    @Test
    void anotherUsersUploadCannotBeAttached() throws Exception {
        String pending = upload(alice);
        create(bob, bob.id(), pending).andExpect(status().isNotFound());
        create(bob, alice.id(), pending).andExpect(status().isNotFound());
        save(alice, pending);
        create(bob, bob.id(), pending).andExpect(status().isNotFound());

        for (String path : List.of(UPLOADS.resolve(pending).toString(), "/uploads/" + pending, "../" + pending)) {
            create(bob, bob.id(), path).andExpect(status().isNotFound());
        }
        assertEquals(List.of(), recordingsOf(bob));
        assertEquals(1, recordingsOf(alice).size());
    }

    @Test
    void anUploadIsSavedOnlyOnceEvenWhenRequestsRace() throws Exception {
        String key = upload(alice);
        Callable<Integer> attempt = () -> create(alice, alice.id(), key).andReturn().getResponse().getStatus();
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Integer> results = new ArrayList<>();
            for (var result : pool.invokeAll(List.of(attempt, attempt, attempt, attempt))) {
                results.add(result.get());
            }
            results.sort(null);
            assertEquals(List.of(201, 404, 404, 404), results);
        } finally {
            pool.shutdown();
        }
        assertEquals(1, recordingsOf(alice).size());
    }

    /** Null is a recording saved before ownership existed, with or without an owner. */
    @ParameterizedTest
    @NullSource
    @EnumSource(value = RecordingStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "ACTIVE")
    void unavailableRecordingsAreHiddenEvenFromTheirOwner(RecordingStatus status) throws Exception {
        assertHidden(status, new ObjectId(alice.id()));
    }

    @Test
    void ownerlessRecordingsAreHiddenEvenWhenAUserListsThem() throws Exception {
        assertHidden(null, null);
        assertHidden(RecordingStatus.ACTIVE, null);
    }

    private void assertHidden(RecordingStatus status, ObjectId owner) throws Exception {
        FileDocument recording = new FileDocument();
        recording.setOwnerId(owner);
        recording.setStatus(status);
        recording.setStorageKey(UUID.randomUUID() + ".npy");
        Files.writeString(UPLOADS.resolve(recording.getStorageKey()), "Private");
        recording.setPath(UPLOADS.resolve(recording.getStorageKey()).toString());
        recording.setReport("Private");
        recording = files.save(recording);
        String id = recording.getId().toHexString();

        UserDocument user = users.findById(new ObjectId(alice.id())).orElseThrow();
        user.setFiles(new ArrayList<>(List.of(recording.getId())));
        users.save(user);
        AnalysisDocument analysis = new AnalysisDocument();
        analysis.setUserId(user.getId());
        analysis.setRecordingId(recording.getId());
        analysis.setReport("Private");
        analysis = analyses.save(analysis);

        assertEquals(List.of(), recordingsOf(alice));
        download(alice, id).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("File not found"));
        mvc.perform(post("/user/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", alice.email(), "password", "secret123"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.files.length()").value(0));
        mvc.perform(get("/api/v1/analyses").header("Authorization", alice.bearer()))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/v1/analyses/" + analysis.getId().toHexString())
                        .header("Authorization", alice.bearer()))
                .andExpect(status().isNotFound());
        ask(alice, "/files/delete", Map.of("fileId", id)).andExpect(status().isNotFound());
        if (status != RecordingStatus.PENDING) {
            create(alice, alice.id(), recording.getStorageKey()).andExpect(status().isNotFound());
        }
        FileDocument kept = files.findById(recording.getId()).orElseThrow();
        assertEquals(owner, kept.getOwnerId(), "reading must never assign an owner");
    }

    @Test
    void theOwnerDownloadsTheExactFileAsAPrivateAttachment() throws Exception {
        String id = save(alice, upload(alice));

        download(alice, id)
                .andExpect(status().isOk())
                .andExpect(content().bytes(SampleRecording.npy().getBytes()))
                .andExpect(content().contentType(MediaType.APPLICATION_OCTET_STREAM))
                .andExpect(header().longValue("Content-Length", SampleRecording.npy().getSize()))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"recording-" + id + ".npy\""))
                .andExpect(header().stringValues("Cache-Control", "no-store"))
                .andExpect(header().stringValues("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void aMissingFileOrBadIdIsNotFoundWithoutRevealingAPath() throws Exception {
        String key = upload(alice);
        String id = save(alice, key);
        Files.delete(UPLOADS.resolve(key));

        for (String requested : List.of(id, new ObjectId().toHexString(), "not-an-id", "..%2f..%2fsecret")) {
            String body = download(alice, requested)
                    .andExpect(result -> assertTrue(List.of(400, 404).contains(result.getResponse().getStatus())))
                    .andReturn().getResponse().getContentAsString();
            assertFalse(body.contains(UPLOADS.getFileName().toString()), body);
        }
        download(alice, id).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Recording file is unavailable"));
    }

    @Test
    void responsesNeverContainServerPaths() throws Exception {
        String id = save(alice, upload(alice));
        String analysis = analysisOf(alice);
        String folder = UPLOADS.getFileName().toString();
        for (ResultActions response : List.of(
                ask(alice, "/user/getUser", Map.of()),
                mvc.perform(get("/api/v1/analyses").header("Authorization", alice.bearer())),
                mvc.perform(get("/api/v1/analyses/" + analysis).header("Authorization", alice.bearer())),
                mvc.perform(multipart("/upload").file(SampleRecording.npy()).header("Authorization", alice.bearer())),
                create(alice, alice.id(), upload(alice)),
                ask(alice, "/files/delete", Map.of("fileId", id)))) {
            String body = response.andExpect(result ->
                            assertTrue(result.getResponse().getStatus() < 300))
                    .andReturn().getResponse().getContentAsString();
            assertFalse(body.contains(folder), body);
        }
    }

    @Test
    void recordingsHaveNoStaticUrl() throws Exception {
        String key = upload(alice);
        save(alice, key);
        for (Account account : List.of(alice, bob)) {
            mvc.perform(get("/uploads/" + key).header("Authorization", account.bearer()))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void unfinishedDeletionsAreListedForTheirOwnerUntilRetried() throws Exception {
        String unfinished = save(alice, upload(alice));
        String expired = save(alice, upload(alice));
        String saved = save(alice, upload(alice));
        Instant asked = Instant.parse("2026-01-02T03:04:05Z");
        files.markDeleting(new ObjectId(unfinished), new ObjectId(alice.id()), asked);
        files.markDeleting(new ObjectId(expired), new ObjectId(alice.id()), asked);
        mongo.getCollection("files").updateOne(new Document("_id", new ObjectId(expired)),
                new Document("$set", new Document("expiredUpload", true)));

        unfinishedDeletions(alice).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].length()").value(3))
                .andExpect(jsonPath("$[0].id").value(unfinished))
                .andExpect(jsonPath("$[0].createdAt").exists())
                .andExpect(jsonPath("$[0].deletionRequestedAt").value("2026-01-02T03:04:05Z"));
        unfinishedDeletions(bob).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

        ask(alice, "/files/delete", Map.of("fileId", unfinished)).andExpect(status().isOk());

        unfinishedDeletions(alice).andExpect(jsonPath("$.length()").value(0));
        assertEquals(List.of(saved), recordingsOf(alice));
    }

    private ResultActions unfinishedDeletions(Account account) throws Exception {
        return mvc.perform(get("/api/v1/recordings/unfinished-deletions").header("Authorization", account.bearer()));
    }

    @Test
    void aMigratedRecordingWorksForItsOwnerOnly() throws Exception {
        String name = System.currentTimeMillis() + ".npy";
        Files.write(UPLOADS.resolve(name), SampleRecording.npy().getBytes());
        Document old = new Document("path", "/uploads/" + name).append("report", "Old").append("predictions", List.of(0, 2));
        mongo.getCollection("files").insertOne(old);
        ObjectId id = old.getObjectId("_id");
        users.linkRecording(new ObjectId(alice.id()), id);
        OwnershipMigration migration = new OwnershipMigration(mongo.getDb(), UPLOADS, List.of(), true);
        Path backup = Files.createTempDirectory("sleepsense-backup-").resolve("files.jsonl");
        migration.backup(backup);
        assertEquals(List.of(), recordingsOf(alice));

        migration.apply(migration.plan().id(), backup);

        assertEquals(List.of(id.toHexString()), recordingsOf(alice));
        download(alice, id.toHexString()).andExpect(status().isOk())
                .andExpect(content().bytes(SampleRecording.npy().getBytes()));
        download(bob, id.toHexString()).andExpect(status().isNotFound());
        ask(alice, "/files/delete", Map.of("fileId", id.toHexString())).andExpect(status().isOk());
        assertFalse(Files.exists(UPLOADS.resolve(name)));
    }

    @Test
    void backgroundJobsAreOffByDefault() {
        assertEquals(0, context.getBeanNamesForType(OwnershipMigration.class).length);
        assertEquals(0, context.getBeanNamesForType(DeletionRecoveryJob.class).length);
        assertEquals(0, context.getBeanNamesForType(UnsavedUploadCleanupJob.class).length);
        assertFalse(context.getBeanNamesForType(AnalysisBackfillRunner.class).length > 0);
    }

    private Account account(String name) throws Exception {
        String email = name + "-" + UUID.randomUUID() + "@example.test";
        String id = mapper.readTree(mvc.perform(post("/user/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", name, "email", email, "password", "secret123"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).at("/user/_id").asText();
        String token = mapper.readTree(mvc.perform(post("/api/v1/auth/token").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "secret123"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("token").asText();
        return new Account(id, email, "Bearer " + token);
    }

    private String upload(Account account) throws Exception {
        return mapper.readTree(mvc.perform(multipart("/upload").file(SampleRecording.npy())
                        .header("Authorization", account.bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("storageKey").asText();
    }

    private ResultActions download(Account account, String id) throws Exception {
        return mvc.perform(get(URI.create("/api/v1/recordings/" + id + "/file"))
                .header("Authorization", account.bearer()));
    }

    private ResultActions create(Account account, String userId, String path) throws Exception {
        return ask(account, "/files/create", Map.of("userId", userId, "path", path, "report", REPORT,
                "predictions", List.of(0, 2)));
    }

    private String save(Account account, String key) throws Exception {
        return mapper.readTree(create(account, account.id(), key)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.file.predictions.length()").value(2))
                .andReturn().getResponse().getContentAsString()).at("/file/_id").asText();
    }

    private String analysisOf(Account account) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/analyses").header("Authorization", account.bearer()))
                .andReturn().getResponse().getContentAsString()).at("/content/0/id").asText();
    }

    private List<String> recordingsOf(Account account) throws Exception {
        List<String> ids = new ArrayList<>();
        mapper.readTree(ask(account, "/user/getUser", Map.of())
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString())
                .at("/user/files").forEach(file -> ids.add(file.get("_id").asText()));
        return ids;
    }

    private ResultActions ask(Account account, String route, Map<String, ?> body) throws Exception {
        return mvc.perform(post(route).header("Authorization", account.bearer())
                .contentType(MediaType.APPLICATION_JSON).content(json(body)));
    }

    private String json(Object value) throws Exception {
        return mapper.writeValueAsString(value);
    }

    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("sleepsense-ownership-it-");
        } catch (IOException error) {
            throw new IllegalStateException("Could not create test upload directory", error);
        }
    }
}
