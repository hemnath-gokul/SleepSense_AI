package com.sleepsense.files;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import com.sleepsense.analysis.AnalysisBackfillService;
import com.sleepsense.analysis.AnalysisDocument;
import com.sleepsense.analysis.AnalysisRepository;
import com.sleepsense.common.error.ApiException;
import com.sleepsense.files.RecordingDeletionService.CleanupResult;
import com.sleepsense.files.dto.CreateFileRequest;
import com.sleepsense.support.SampleRecording;
import com.sleepsense.support.TestMongo;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Real database and files; a step fails only where a test makes it fail. */
@EnabledIf("com.sleepsense.support.TestMongo#available")
@SpringBootTest
class RecordingDeletionIntegrationTest {

    private static final Duration EXPIRY = Duration.ofHours(24);
    private static final Path UPLOADS = temporaryDirectory();

    @Autowired private RecordingDeletionService deletions;
    @Autowired private FileService fileService;
    @Autowired private AnalysisBackfillService backfill;
    @Autowired private MongoTemplate mongo;
    @MockitoSpyBean private FileRepository files;
    @MockitoSpyBean private UserRepository users;
    @MockitoSpyBean private AnalysisRepository analyses;
    @MockitoSpyBean private UploadService uploads;

    private ObjectId owner;
    private ObjectId other;

    private enum Step { FILE, ANALYSES, USER_REFERENCE, RECORD }

    private record Saved(ObjectId id, Path file) {
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestMongo.register(registry);
        registry.add("app.uploads.dir", UPLOADS::toString);
        registry.add("app.security.jwt-secret", () -> "integration-test-secret-that-is-long-enough");
    }

    @BeforeEach
    void cleanState() {
        files.deleteAll();
        analyses.deleteAll();
        users.deleteAll();
        owner = user();
        other = user();
    }

    @Test
    void removesEverythingThatBelongsToTheRecordingAndNothingElse() throws Exception {
        Saved deleted = recording(owner);
        Saved kept = recording(owner);
        Saved othersRecording = recording(other);

        deletions.delete(owner, deleted.id());

        assertGone(owner, deleted);
        assertIntact(owner, kept);
        assertIntact(other, othersRecording);
        assertStatus(404, () -> deletions.delete(owner, deleted.id()));
    }

    @Test
    void anotherUserCannotStartOrResumeADeletion() throws Exception {
        Saved recording = recording(owner);
        assertStatus(404, () -> deletions.delete(other, recording.id()));
        assertIntact(owner, recording);

        interruptAt(Step.FILE, recording);
        assertStatus(404, () -> deletions.delete(other, recording.id()));
        assertTrue(Files.exists(recording.file()));
    }

    @ParameterizedTest
    @EnumSource(Step.class)
    void aFailedStepHidesTheRecordingAndTheOwnerCanRetry(Step step) throws Exception {
        Saved recording = recording(owner);

        interruptAt(step, recording);

        assertHidden(recording);
        FileDocument record = files.findById(recording.id()).orElseThrow();
        assertEquals(RecordingStatus.DELETING, record.getStatus(), "the record must outlive every other step");
        assertNull(record.getReport());

        deletions.delete(owner, recording.id());
        assertGone(owner, recording);
    }

    @ParameterizedTest
    @EnumSource(Step.class)
    void recoveryCompletesAnInterruptedDeletion(Step step) throws Exception {
        Saved recording = recording(owner);
        Saved active = recording(owner);
        interruptAt(step, recording);

        assertEquals(0, deletions.recoverInterrupted(), "a recent deletion may still be running");
        makeOld(recording);

        assertEquals(1, deletions.recoverInterrupted());
        assertGone(owner, recording);
        assertIntact(owner, active);
        assertEquals(0, deletions.recoverInterrupted());
    }

    @Test
    void recoveryStopsAfterAFixedNumberOfAttempts() throws Exception {
        Saved recording = recording(owner);
        interruptAt(Step.FILE, recording);
        failAt(Step.FILE);

        for (int attempt = 1; attempt <= RecordingDeletionService.MAX_AUTOMATIC_ATTEMPTS + 2; attempt++) {
            makeOld(recording);
            assertEquals(0, deletions.recoverInterrupted());
            assertEquals(Math.min(attempt, RecordingDeletionService.MAX_AUTOMATIC_ATTEMPTS),
                    files.findById(recording.id()).orElseThrow().getDeletionAttempts());
        }
        assertHidden(recording);

        reset(uploads);
        deletions.delete(owner, recording.id());
        assertGone(owner, recording);
    }

    @Test
    void recoveryContinuesPastARecordingItCannotDelete() throws Exception {
        Saved stuck = recording(owner);
        Saved next = recording(owner);
        interruptAt(Step.FILE, stuck);
        interruptAt(Step.FILE, next);
        Files.delete(stuck.file());
        Files.createDirectory(stuck.file());
        makeOld(stuck);
        makeOld(next);

        assertEquals(1, deletions.recoverInterrupted());
        assertGone(owner, next);
        assertTrue(Files.exists(stuck.file()));
    }

    @Test
    void recoveryHandlesALimitedBatch() throws Exception {
        for (int index = 0; index <= RecordingDeletionService.RECOVERY_BATCH; index++) {
            Saved recording = recording(owner);
            files.markDeleting(recording.id(), owner, Instant.now());
            makeOld(recording);
        }
        assertEquals(RecordingDeletionService.RECOVERY_BATCH, deletions.recoverInterrupted());
        assertEquals(1, deletions.recoverInterrupted());
    }

    @Test
    void recoveryIgnoresRecordsWhoseOwnerNeverAskedForDeletion() throws Exception {
        Saved recording = recording(owner);
        set(recording, "status", RecordingStatus.DELETING);
        makeOld(recording);

        assertEquals(0, deletions.recoverInterrupted());
        assertTrue(Files.exists(recording.file()));
    }

    @Test
    void aFileThatIsAlreadyMissingDoesNotBlockDeletion() throws Exception {
        Saved recording = recording(owner);
        Files.delete(recording.file());

        deletions.delete(owner, recording.id());

        assertGone(owner, recording);
    }

    @Test
    void concurrentDeletionsAndRecoveryAllFinishCleanly() throws Exception {
        for (int round = 0; round < 10; round++) {
            Saved recording = recording(owner);
            Callable<Integer> delete = () -> statusOf(() -> deletions.delete(owner, recording.id()));
            List<Integer> results = together(List.of(delete, delete, delete, delete, () -> {
                deletions.recoverInterrupted();
                return 200;
            }));
            assertTrue(List.of(200, 404).containsAll(results), results.toString());
            assertTrue(results.subList(0, 4).contains(200), results.toString());
            assertGone(owner, recording);
        }
    }

    @Test
    void downloadsEitherCompleteOrAreRefusedDuringDeletion() throws Exception {
        byte[] expected = SampleRecording.npy().getBytes();
        for (int round = 0; round < 10; round++) {
            Saved recording = recording(owner);
            Callable<Integer> download = () -> statusOf(() -> {
                try (var content = fileService.open(owner, recording.id().toHexString()).content()) {
                    assertArrayEquals(expected, content.readAllBytes());
                }
            });
            List<Integer> results = together(List.of(download, download,
                    () -> statusOf(() -> deletions.delete(owner, recording.id())), download, download));
            assertTrue(List.of(200, 404).containsAll(results), results.toString());
            assertEquals(200, results.get(2));
            assertGone(owner, recording);
        }
    }

    @Test
    void aDownloadThatAlreadyStartedSurvivesDeletion() throws Exception {
        Saved recording = recording(owner);
        try (var content = fileService.open(owner, recording.id().toHexString()).content()) {
            deletions.delete(owner, recording.id());
            assertArrayEquals(SampleRecording.npy().getBytes(), content.readAllBytes());
        }
        assertGone(owner, recording);
    }

    @ParameterizedTest
    @EnumSource(value = RecordingStatus.class, names = {"QUARANTINED", "PENDING"})
    void recordingsThatAreNotActiveAreKept(RecordingStatus status) throws Exception {
        Saved recording = recording(owner);
        set(recording, "status", status);
        makeOld(recording);

        assertStatus(404, () -> deletions.delete(owner, recording.id()));
        assertEquals(0, deletions.recoverInterrupted());

        assertTrue(Files.exists(recording.file()));
        assertEquals("Private", files.findById(recording.id()).orElseThrow().getReport());
    }

    @ParameterizedTest
    @EnumSource(Sharing.class)
    void sharedRecordingsAreKeptBeforeAndDuringDeletion(Sharing sharing) throws Exception {
        Saved untouched = recording(owner);
        share(untouched, sharing);
        assertStatus(409, () -> deletions.delete(owner, untouched.id()));
        assertIntact(owner, untouched);

        Saved started = recording(owner);
        files.markDeleting(started.id(), owner, Instant.now());
        share(started, sharing);
        makeOld(started);
        assertStatus(409, () -> deletions.delete(owner, started.id()));
        assertEquals(0, deletions.recoverInterrupted());
        assertTrue(Files.exists(started.file()));
        assertHidden(started);
    }

    private enum Sharing { STORAGE_KEY, LEGACY_PATH, OTHER_USERS_ANALYSIS, OTHER_USERS_REFERENCE }

    private void share(Saved recording, Sharing sharing) {
        String name = recording.file().getFileName().toString();
        FileDocument second = new FileDocument();
        switch (sharing) {
            case STORAGE_KEY -> second.setStorageKey(name);
            case LEGACY_PATH -> second.setPath("/app/uploads/" + name);
            case OTHER_USERS_ANALYSIS -> analysis(other, recording.id());
            case OTHER_USERS_REFERENCE -> users.linkRecording(other, recording.id());
        }
        if (second.getStorageKey() != null || second.getPath() != null) {
            files.save(second);
        }
    }

    @Test
    void filesOutsideTheUploadDirectoryAreNeverDeleted() throws Exception {
        Path outside = Files.createTempFile("sleepsense-outside-", ".npy");
        try {
            Saved wrongPath = recording(owner);
            set(wrongPath, "path", outside.toString());
            Saved traversal = recording(owner);
            set(traversal, "storageKey", "../" + outside.getFileName());
            set(traversal, "path", outside.toString());

            for (Saved recording : List.of(wrongPath, traversal)) {
                assertStatus(409, () -> deletions.delete(owner, recording.id()));
                files.markDeleting(recording.id(), owner, Instant.now());
                makeOld(recording);
            }
            assertEquals(0, deletions.recoverInterrupted());
            assertTrue(Files.exists(outside));
            assertTrue(Files.exists(wrongPath.file()));
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void anAnalysisWrittenDuringDeletionIsNotLeftBehind() throws Exception {
        Saved recording = recording(owner);
        analyses.deleteByUserIdAndRecordingId(owner, recording.id());
        doAnswer(call -> {
            deletions.delete(owner, recording.id());
            return mongo.save(call.getArgument(0));
        }).when(analyses).save(any());

        backfill.ensureForUser(owner);

        reset(analyses);
        assertGone(owner, recording);
    }

    @Test
    void aReferenceWrittenDuringDeletionIsNotLeftBehind() throws Exception {
        Saved recording = recording(owner);
        deletions.delete(owner, recording.id());
        users.linkRecording(owner, recording.id());

        deletions.discardIfDeleted(owner, recording.id());

        assertGone(owner, recording);
    }

    @Test
    void cleanupRemovesOnlyExpiredUnsavedUploads() throws Exception {
        Saved expired = upload(EXPIRY.plusMinutes(1));
        Saved recent = upload(EXPIRY.minusMinutes(1));
        Saved undated = upload(EXPIRY.plusDays(9));
        set(undated, "createdAt", null);
        Saved ownerless = upload(EXPIRY.plusDays(9));
        set(ownerless, "ownerId", null);
        List<Saved> kept = new ArrayList<>(List.of(recent, undated, ownerless));
        for (String status : new String[] {"ACTIVE", "QUARANTINED", null}) {
            Saved other = upload(EXPIRY.plusDays(9));
            set(other, "status", status);
            kept.add(other);
        }

        assertEquals(new CleanupResult(1, 0, 0), deletions.removeExpiredUploads(EXPIRY));
        assertEquals(new CleanupResult(0, 0, 0), deletions.removeExpiredUploads(EXPIRY));

        assertGone(owner, expired);
        for (Saved upload : kept) {
            assertTrue(Files.exists(upload.file()));
            assertTrue(files.existsById(upload.id()));
        }
        save(recent);
        assertTrue(Files.exists(recent.file()));
    }

    @ParameterizedTest
    @EnumSource(Step.class)
    void anInterruptedCleanupResumes(Step step) throws Exception {
        Saved upload = upload(EXPIRY.plusDays(1));
        failAt(step);
        assertEquals(new CleanupResult(0, 0, 1), deletions.removeExpiredUploads(EXPIRY));
        reset(files, users, analyses, uploads);
        assertStatus(404, () -> save(upload));
        assertEquals(new CleanupResult(0, 0, 0), deletions.removeExpiredUploads(EXPIRY), "too soon to retry");
        makeOld(upload);

        assertEquals(new CleanupResult(1, 0, 0), deletions.removeExpiredUploads(EXPIRY));
        assertGone(owner, upload);
    }

    @Test
    void cleanupDoesNotResumeDeletionsStartedByAnOwner() throws Exception {
        Saved recording = recording(owner);
        interruptAt(Step.FILE, recording);
        makeOld(recording);

        assertEquals(new CleanupResult(0, 0, 0), deletions.removeExpiredUploads(EXPIRY));
        assertTrue(Files.exists(recording.file()));
    }

    @Test
    void anUploadIsEitherSavedOrRemovedNeverBoth() throws Exception {
        for (int round = 0; round < 30; round++) {
            Saved upload = upload(EXPIRY.plusDays(1));
            Callable<Integer> cleanup = () -> deletions.removeExpiredUploads(EXPIRY).removed();
            List<Integer> results = together(List.of(cleanup, () -> statusOf(() -> save(upload)), cleanup));
            int removed = results.get(0) + results.get(2);

            if (results.get(1) == 200) {
                assertEquals(0, removed);
                assertArrayEquals(SampleRecording.npy().getBytes(), Files.readAllBytes(upload.file()));
                assertEquals(RecordingStatus.ACTIVE, files.findById(upload.id()).orElseThrow().getStatus());
                deletions.delete(owner, upload.id());
            } else {
                assertEquals(404, results.get(1));
                assertEquals(1, removed);
                assertGone(owner, upload);
            }
        }
    }

    @Test
    void anUploadSavedAfterCleanupListedItIsKept() throws Exception {
        Saved upload = upload(EXPIRY.plusDays(1));
        doAnswer(call -> {
            save(upload);
            return false;
        }).when(files).existsAnotherWithFile(any(), any(), any());

        assertEquals(new CleanupResult(0, 0, 0), deletions.removeExpiredUploads(EXPIRY));

        assertTrue(Files.exists(upload.file()));
        assertEquals(RecordingStatus.ACTIVE, files.findById(upload.id()).orElseThrow().getStatus());
    }

    @Test
    void sharedOrOutsideUploadsAreQuarantinedAndDoNotBlockTheRest() throws Exception {
        Path outside = Files.createTempFile("sleepsense-outside-", ".npy");
        try {
            List<Saved> unsafe = new ArrayList<>();
            for (Sharing sharing : Sharing.values()) {
                Saved upload = upload(EXPIRY.plusDays(3));
                share(upload, sharing);
                unsafe.add(upload);
            }
            Saved traversal = upload(EXPIRY.plusDays(3));
            set(traversal, "storageKey", "../" + outside.getFileName());
            set(traversal, "path", outside.toString());
            unsafe.add(traversal);
            Saved ordinary = upload(EXPIRY.plusDays(1));

            assertEquals(new CleanupResult(1, unsafe.size(), 0), deletions.removeExpiredUploads(EXPIRY));
            assertEquals(new CleanupResult(0, 0, 0), deletions.removeExpiredUploads(EXPIRY));

            assertGone(owner, ordinary);
            assertTrue(Files.exists(outside));
            for (Saved upload : unsafe) {
                assertTrue(Files.exists(upload.file()));
                assertEquals(RecordingStatus.QUARANTINED, files.findById(upload.id()).orElseThrow().getStatus());
            }
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void cleanupNeverFollowsALink() throws Exception {
        Path outside = Files.createTempFile("sleepsense-outside-", ".npy");
        try {
            Saved upload = upload(EXPIRY.plusDays(1));
            Files.delete(upload.file());
            try {
                Files.createSymbolicLink(upload.file(), outside);
            } catch (IOException | UnsupportedOperationException error) {
                abort("This machine does not allow creating symbolic links");
            }
            assertEquals(new CleanupResult(0, 0, 1), deletions.removeExpiredUploads(EXPIRY));
            assertTrue(Files.exists(outside));
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void cleanupHandlesALimitedBatch() throws Exception {
        for (int index = 0; index <= RecordingDeletionService.RECOVERY_BATCH; index++) {
            upload(EXPIRY.plusDays(1));
        }
        assertEquals(RecordingDeletionService.RECOVERY_BATCH, deletions.removeExpiredUploads(EXPIRY).removed());
        assertEquals(1, deletions.removeExpiredUploads(EXPIRY).removed());
    }

    /** Uploads through the real service, then sets how long ago that happened. */
    private Saved upload(Duration age) {
        String key = fileService.upload(owner, SampleRecording.npy()).storageKey();
        FileDocument stored = files.findByOwnerIdAndStorageKeyAndStatus(owner, key, RecordingStatus.PENDING)
                .orElseThrow();
        Saved upload = new Saved(stored.getId(), UPLOADS.resolve(key));
        set(upload, "createdAt", Instant.now().minus(age));
        return upload;
    }

    private void save(Saved upload) {
        fileService.create(owner, new CreateFileRequest(
                null, upload.file().getFileName().toString(), "Report", null, List.of(0)));
    }

    private void interruptAt(Step step, Saved recording) throws IOException {
        failAt(step);
        assertStatus(503, () -> deletions.delete(owner, recording.id()));
        reset(files, users, analyses, uploads);
    }

    private void failAt(Step step) throws IOException {
        IllegalStateException failure = new IllegalStateException("injected");
        switch (step) {
            case FILE -> doThrow(new IOException("injected")).when(uploads).delete(any());
            case ANALYSES -> doThrow(failure).when(analyses).deleteByUserIdAndRecordingId(any(), any());
            case USER_REFERENCE -> doThrow(failure).when(users).unlinkRecording(any(), any());
            case RECORD -> doThrow(failure).when(files).deleteByIdAndOwnerIdAndStatus(any(), any(), any());
        }
    }

    private Saved recording(ObjectId ownerId) throws IOException {
        StoredUpload stored = uploads.store(SampleRecording.npy());
        FileDocument recording = new FileDocument();
        recording.setOwnerId(ownerId);
        recording.setStatus(RecordingStatus.ACTIVE);
        recording.setStorageKey(stored.storageKey());
        recording.setPath(stored.path());
        recording.setReport("Private");
        recording.setPredictions(List.of(0, 2));
        ObjectId id = files.save(recording).getId();
        users.linkRecording(ownerId, id);
        analysis(ownerId, id);
        return new Saved(id, UPLOADS.resolve(stored.storageKey()));
    }

    private void analysis(ObjectId userId, ObjectId recordingId) {
        AnalysisDocument analysis = new AnalysisDocument();
        analysis.setUserId(userId);
        analysis.setRecordingId(recordingId);
        analysis.setReport("Private");
        analyses.save(analysis);
    }

    private ObjectId user() {
        UserDocument user = new UserDocument();
        user.setEmail(UUID.randomUUID() + "@example.test");
        return users.save(user).getId();
    }

    private void set(Saved recording, String field, Object value) {
        mongo.updateFirst(Query.query(Criteria.where("_id").is(recording.id())),
                Update.update(field, value), FileDocument.class);
    }

    private void makeOld(Saved recording) {
        set(recording, "updatedAt", Instant.now().minus(RecordingDeletionService.QUIET_PERIOD).minusSeconds(1));
    }

    private void assertGone(ObjectId userId, Saved recording) {
        assertFalse(Files.exists(recording.file()));
        assertFalse(files.existsById(recording.id()));
        assertFalse(analyses.existsByUserIdAndRecordingId(userId, recording.id()));
        assertFalse(users.findById(userId).orElseThrow().getFiles().contains(recording.id()));
    }

    private void assertIntact(ObjectId userId, Saved recording) {
        assertTrue(Files.exists(recording.file()));
        assertEquals("Private", files.findById(recording.id()).orElseThrow().getReport());
        assertEquals(RecordingStatus.ACTIVE, files.findById(recording.id()).orElseThrow().getStatus());
        assertTrue(analyses.existsByUserIdAndRecordingId(userId, recording.id()));
        assertTrue(users.findById(userId).orElseThrow().getFiles().contains(recording.id()));
    }

    private void assertHidden(Saved recording) {
        assertEquals(List.of(), fileService.listFor(owner).stream()
                .filter(file -> file.id().equals(recording.id().toHexString())).toList());
        assertStatus(404, () -> fileService.open(owner, recording.id().toHexString()));
    }

    private interface Action {
        void run() throws Exception;
    }

    private static int statusOf(Action action) throws Exception {
        try {
            action.run();
            return 200;
        } catch (ApiException error) {
            return error.getStatus().value();
        }
    }

    private static void assertStatus(int expected, Action action) {
        assertEquals(expected, assertThrows(ApiException.class, action::run).getStatus().value());
    }

    private static List<Integer> together(List<Callable<Integer>> actions) throws Exception {
        var pool = Executors.newFixedThreadPool(actions.size());
        try {
            List<Integer> results = new ArrayList<>();
            for (var result : pool.invokeAll(actions)) {
                results.add(result.get());
            }
            return results;
        } finally {
            pool.shutdown();
        }
    }

    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("sleepsense-deletion-it-");
        } catch (IOException error) {
            throw new IllegalStateException("Could not create test upload directory", error);
        }
    }
}
