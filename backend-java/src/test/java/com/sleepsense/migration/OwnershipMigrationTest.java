package com.sleepsense.migration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.sleepsense.migration.OwnershipMigration.Category;
import com.sleepsense.migration.OwnershipMigration.Decision;
import com.sleepsense.migration.OwnershipMigration.Plan;
import com.sleepsense.migration.OwnershipMigration.Reason;
import com.sleepsense.migration.OwnershipMigration.Result;
import com.sleepsense.support.TestMongo;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.stubbing.Answer;

/** Synthetic records in a disposable database; files live in a temporary folder. */
@EnabledIf("com.sleepsense.support.TestMongo#available")
class OwnershipMigrationTest {

    private static final String FORMER = "/app/uploads";

    @TempDir
    Path root;

    private String uri;
    private MongoClient client;
    private MongoDatabase database;
    private Path uploads;
    private long nextName = 1_700_000_000_000L;
    private ObjectId alice;
    private ObjectId bob;

    @BeforeEach
    void setUp() throws IOException {
        uploads = Files.createDirectory(root.resolve("uploads"));
        uri = TestMongo.newDatabase();
        client = MongoClients.create(uri);
        database = client.getDatabase(new ConnectionString(uri).getDatabase());
        alice = user("alice");
        bob = user("bob");
    }

    @AfterEach
    void tearDown() {
        database.drop();
        client.close();
    }

    // Classification

    @Test
    void aSingleUncontestedReferenceIsVerified() throws Exception {
        String name = file();
        ObjectId id = record("/uploads/" + name, alice);
        analysis(id, alice);

        assertEquals(List.of(new Decision(id, Reason.VERIFIED, alice, name)), trusting().plan().decisions());
    }

    @Test
    void everyFormerWayOfWritingAPathIsUnderstood() throws Exception {
        for (String folder : List.of("/uploads", FORMER, uploads.toString(), uploads.toString().replace('\\', '/'))) {
            record(folder + "/" + file(), alice);
        }
        assertEquals(4, count(trusting().plan(), Reason.VERIFIED));
    }

    @Test
    void userListsAreNotTrustedUnlessTheOperatorVouchesForThem() throws Exception {
        record("/uploads/" + file(), alice);

        assertEquals(1, count(cautious().plan(), Reason.UNTRUSTED_REFERENCE));
    }

    @Test
    void missingEvidenceIsAmbiguous() throws Exception {
        ObjectId none = record("/uploads/" + file());
        ObjectId onlyAnalysis = record("/uploads/" + file());
        analysis(onlyAnalysis, alice);

        assertReason(Reason.NO_REFERENCE, none, onlyAnalysis);
        assertEquals(Category.AMBIGUOUS, Reason.NO_REFERENCE.category());
    }

    @Test
    void forgedOrContradictoryEvidenceIsAConflict() throws Exception {
        assertReason(Reason.SEVERAL_USERS, record("/uploads/" + file(), alice, bob));

        ObjectId textReference = record("/uploads/" + file(), alice);
        users().updateOne(new Document("_id", bob),
                new Document("$push", new Document("files", textReference.toHexString())));
        assertReason(Reason.SEVERAL_USERS, textReference);

        ObjectId capitals = record("/uploads/" + file(), alice);
        users().updateOne(new Document("_id", bob),
                new Document("$push", new Document("files", capitals.toHexString().toUpperCase())));
        assertReason(Reason.SEVERAL_USERS, capitals);

        ObjectId othersAnalysis = record("/uploads/" + file(), alice);
        analysis(othersAnalysis, bob);
        assertReason(Reason.OTHER_USERS_ANALYSIS, othersAnalysis);

        ObjectId deletedUsersAnalysis = record("/uploads/" + file(), alice);
        analysis(deletedUsersAnalysis, new ObjectId());
        assertReason(Reason.OTHER_USERS_ANALYSIS, deletedUsersAnalysis);

        ObjectId otherOwner = record("/uploads/" + file(), alice);
        set(otherOwner, "ownerId", bob);
        assertReason(Reason.OTHER_OWNER_RECORDED, otherOwner);
    }

    @Test
    void recordsThatPointToOneFileAreShared() throws Exception {
        String name = file();
        ObjectId first = record("/uploads/" + name, alice);
        ObjectId forged = record(FORMER + "/" + name, bob);
        assertReason(Reason.SHARED_FILE, first, forged);

        String managedName = file();
        files().insertOne(new Document("ownerId", bob).append("status", "ACTIVE").append("storageKey", managedName));
        assertReason(Reason.SHARED_FILE, record("/uploads/" + managedName, alice));
    }

    @Test
    void aFileThatIsMissingOrNotARegularFileIsReported() throws Exception {
        ObjectId missing = record("/uploads/1600000000000.npy", alice);
        Files.createDirectory(uploads.resolve("1600000000001.npy"));
        ObjectId folder = record("/uploads/1600000000001.npy", alice);

        assertReason(Reason.MISSING_FILE, missing, folder);
    }

    @Test
    void pathsOutsideTheUploadFolderAreNeverFollowed() throws Exception {
        Files.writeString(root.resolve("1600000000000.npy"), "outside");
        Files.writeString(uploads.resolve("night.edf"), "unsupported name");
        List<ObjectId> ids = new ArrayList<>();
        for (String path : Arrays.asList(
                root + "/1600000000009.npy", "/uploads/../1600000000008.npy", "../1600000000007.npy",
                "/etc/passwd", "/uploads/night.edf", "", null)) {
            ids.add(record(path, alice));
        }
        assertReason(Reason.OUTSIDE_UPLOAD_DIRECTORY, ids.toArray(ObjectId[]::new));
    }

    @Test
    void recordsTheNewApplicationManagesAreLeftOut() throws Exception {
        for (String status : List.of("ACTIVE", "PENDING", "DELETING", "QUARANTINED")) {
            files().insertOne(new Document("ownerId", alice).append("status", status).append("storageKey", file()));
        }
        files().insertOne(new Document("status", "QUARANTINED").append("storageKey", file()));
        assertEquals(List.of(), trusting().plan().decisions());

        ObjectId ownerless = record("/uploads/" + file(), alice);
        set(ownerless, "status", "ACTIVE");
        assertReason(Reason.UNEXPECTED_STATE, ownerless);
    }

    @Test
    void filesWithoutARecordAreListedAndKept() throws Exception {
        record("/uploads/" + file(), alice);
        String unregistered = file();

        assertEquals(List.of(unregistered), trusting().plan().unregisteredFiles());

        applyAll(trusting());
        assertTrue(Files.exists(uploads.resolve(unregistered)));
    }

    // Safety gates

    @Test
    void planningAndBackingUpChangeNothing() throws Exception {
        variety();
        Map<String, List<Document>> before = snapshot();
        List<String> collections = database.listCollectionNames().into(new ArrayList<>());
        List<String> filesBefore = listing();

        trusting().plan();
        trusting().backup(root.resolve("backup.jsonl"));

        assertEquals(before, snapshot());
        assertEquals(collections, database.listCollectionNames().into(new ArrayList<>()));
        assertEquals(filesBefore, listing());
    }

    @Test
    void applyNeedsTheExactPlanThatWasReviewed() throws Exception {
        record("/uploads/" + file(), alice);
        Path backup = backup(trusting());
        String reviewed = trusting().plan().id();
        assertRefused(() -> trusting().apply(null, backup));
        assertRefused(() -> trusting().apply("wrong", backup));
        assertRefused(() -> cautious().apply(reviewed, backup));

        record("/uploads/" + file(), bob);
        Path newerBackup = root.resolve("newer.jsonl");
        trusting().backup(newerBackup);
        assertNotEquals(reviewed, trusting().plan().id());
        assertRefused(() -> trusting().apply(reviewed, newerBackup));

        assertNothingMigrated();
    }

    @Test
    void applyNeedsABackupThatMatchesTheDatabase() throws Exception {
        record("/uploads/" + file(), alice);
        String plan = trusting().plan().id();
        assertRefused(() -> trusting().apply(plan, null));
        assertRefused(() -> trusting().apply(plan, root.resolve("absent.jsonl")));

        Path backup = backup(trusting());
        String good = Files.readString(backup);
        for (String damaged : List.of("", good.substring(0, good.length() / 2), good + good,
                good.replace("Report", "Other"), "not json\n")) {
            Files.writeString(backup, damaged);
            assertRefused(() -> trusting().apply(plan, backup));
        }
        assertNothingMigrated();

        Files.writeString(backup, good);
        assertEquals(new Result(1, 0), trusting().apply(plan, backup));
    }

    @Test
    void theBackupHoldsEveryRecordAndIsNeverOverwrittenOrPublished() throws Exception {
        variety();
        Path backup = backup(trusting());

        List<Document> restored = Files.readAllLines(backup).stream().map(Document::parse).toList();
        assertEquals(snapshot().get("files"), restored);
        assertRefused(() -> trusting().backup(backup));
        assertRefused(() -> trusting().backup(uploads.resolve("backup.jsonl")));
    }

    @Test
    void aMissingUploadFolderStopsEverything() {
        OwnershipMigration migration = new OwnershipMigration(database, root.resolve("typo"), List.of(), true);
        assertRefused(migration::plan);
    }

    // Apply

    @Test
    void applyAssignsVerifiedRecordsAndQuarantinesTheRest() throws Exception {
        String name = file();
        ObjectId verified = record(FORMER + "/" + name, alice);
        String unresolvedName = file();
        ObjectId unresolved = record("/uploads/" + unresolvedName);
        Document original = find(unresolved);

        assertEquals(new Result(2, 0), applyAll(trusting()));

        Document assigned = find(verified);
        assertEquals(alice, assigned.get("ownerId"));
        assertEquals("ACTIVE", assigned.get("status"));
        assertEquals(name, assigned.get("storageKey"));
        assertEquals(uploads.resolve(name), Path.of(assigned.getString("path")));
        assertEquals("Report", assigned.get("report"));

        Document quarantined = find(unresolved);
        assertEquals("QUARANTINED", quarantined.get("status"));
        assertFalse(quarantined.containsKey("ownerId"));
        assertEquals(original.get("path"), quarantined.get("path"));
        assertTrue(Files.exists(uploads.resolve(unresolvedName)));
    }

    @Test
    void applyingAgainChangesNothing() throws Exception {
        variety();
        OwnershipMigration migration = trusting();
        Path backup = backup(migration);
        String plan = migration.plan().id();
        migration.apply(plan, backup);
        Map<String, List<Document>> after = snapshot();

        assertEquals(new Result(0, 0), migration.apply(plan, backup));
        assertEquals(after, snapshot());
        assertEquals(List.of(), migration.plan().decisions());
    }

    @Test
    void anInterruptionAtAnyWriteCanBeResumedOrRolledBack() throws Exception {
        for (boolean written : List.of(true, false)) {
            int interruptions = 0;
            while (interruptedApplyIsRecoverable(interruptions + 1, written)) {
                interruptions++;
            }
            assertTrue(interruptions > 10, "every stage must be interrupted, not only " + interruptions);
        }
    }

    private boolean interruptedApplyIsRecoverable(int failAt, boolean written) throws Exception {
        for (boolean resume : List.of(true, false)) {
            reset();
            variety();
            Map<String, List<Document>> original = snapshot();
            Path backup = backup(trusting());
            String plan = trusting().plan().id();
            if (!interrupted(failAt, written, broken -> broken.apply(plan, backup))) {
                return false;
            }
            if (resume) {
                trusting().apply(plan, backup);
                assertFullyMigrated();
                assertEquals(new Result(0, 0), trusting().apply(plan, backup));
            } else if (runs().countDocuments() > 0) {
                trusting().rollback(plan);
                assertEquals(original, snapshot(), "interrupted at write " + failAt);
            }
        }
        return true;
    }

    @Test
    void aRecordThatChangedSinceTheInterruptionIsLeftAlone() throws Exception {
        ObjectId first = record("/uploads/" + file(), alice);
        ObjectId second = record("/uploads/" + file(), alice);
        Path backup = backup(trusting());
        String plan = interruptAfterFirstRecord(backup);
        assertEquals("ACTIVE", find(first).get("status"));
        assertNull(find(second).get("status"));

        users().updateOne(new Document("_id", bob), new Document("$push", new Document("files", second)));
        Result result = trusting().apply(plan, backup);

        assertEquals(1, result.leftAlone());
        assertNull(find(second).get("status"), "new evidence must not be ignored");
    }

    @Test
    void anUnfinishedRunBlocksADifferentOne() throws Exception {
        record("/uploads/" + file(), alice);
        record("/uploads/" + file(), alice);
        interruptAfterFirstRecord(backup(trusting()));

        Path second = root.resolve("second.jsonl");
        trusting().backup(second);
        assertRefused(() -> trusting().apply(trusting().plan().id(), second));
    }

    /** The first four writes prepare the journal, the fifth changes the first record. */
    private String interruptAfterFirstRecord(Path backup) {
        String plan = trusting().plan().id();
        assertTrue(interrupted(5, true, broken -> broken.apply(plan, backup)));
        return plan;
    }

    // Rollback

    @Test
    void rollbackRestoresTheOriginalState() throws Exception {
        variety();
        Map<String, List<Document>> original = snapshot();
        OwnershipMigration migration = trusting();
        String plan = migration.plan().id();
        Result applied = migration.apply(plan, backup(migration));
        assertEquals(6, applied.changed());

        assertEquals(new Result(6, 0), migration.rollback(plan));

        assertEquals(original, snapshot());
        assertEquals(new Result(0, 0), migration.rollback(plan));
    }

    @Test
    void rollbackRestoresFieldsThatWereAlreadyThere() throws Exception {
        String name = file();
        ObjectId partial = record("/uploads/" + name, alice);
        set(partial, "storageKey", name);
        set(partial, "ownerId", alice);
        set(partial, "status", null);
        ObjectId empty = record("/uploads/" + file());
        set(empty, "ownerId", null);
        Map<String, List<Document>> original = snapshot();
        OwnershipMigration migration = trusting();
        String plan = migration.plan().id();
        assertEquals(new Result(2, 0), migration.apply(plan, backup(migration)));

        migration.rollback(plan);

        assertEquals(original, snapshot());
    }

    @Test
    void aRunMustBeContinuedWithTheSettingsItStartedWith() throws Exception {
        ObjectId first = record("/uploads/" + file(), alice);
        ObjectId second = record("/uploads/" + file(), alice);
        Path backup = backup(trusting());
        String plan = interruptAfterFirstRecord(backup);
        Path otherFolder = Files.createDirectory(root.resolve("other"));
        OwnershipMigration other = new OwnershipMigration(database, otherFolder, List.of(FORMER), true);

        assertRefused(() -> cautious().apply(plan, backup));
        assertRefused(() -> other.apply(plan, backup));
        assertRefused(() -> other.rollback(plan));

        assertEquals(new Result(2, 0), trusting().apply(plan, backup));
        assertRefused(() -> other.rollback(plan));
        assertEquals(new Result(2, 0), cautious().rollback(plan));
        assertNull(find(first).get("status"));
        assertNull(find(second).get("status"));
    }

    @Test
    void anInterruptedRollbackCanBeResumed() throws Exception {
        for (boolean written : List.of(true, false)) {
            boolean interrupted = true;
            for (int failAt = 1; interrupted; failAt++) {
                reset();
                variety();
                Map<String, List<Document>> original = snapshot();
                String plan = trusting().plan().id();
                assertEquals(6, trusting().apply(plan, backup(trusting())).changed());

                interrupted = interrupted(failAt, written, broken -> broken.rollback(plan));

                assertEquals(0, trusting().rollback(plan).leftAlone());
                assertEquals(original, snapshot(), "interrupted at write " + failAt);
            }
        }
    }

    @Test
    void rollbackKeepsChangesMadeAfterTheMigration() throws Exception {
        ObjectId deleting = record("/uploads/" + file(), alice);
        ObjectId removed = record("/uploads/" + file(), alice);
        ObjectId released = record("/uploads/" + file());
        ObjectId edited = record("/uploads/" + file(), alice);
        OwnershipMigration migration = trusting();
        String plan = migration.plan().id();
        migration.apply(plan, backup(migration));
        set(deleting, "status", "DELETING");
        files().deleteOne(new Document("_id", removed));
        set(released, "status", "ACTIVE");
        set(released, "ownerId", bob);
        set(edited, "report", "Newer report");

        assertEquals(new Result(1, 3), migration.rollback(plan));

        assertEquals("DELETING", find(deleting).get("status"));
        assertNull(find(removed));
        assertEquals(bob, find(released).get("ownerId"));
        assertEquals("Newer report", find(edited).get("report"));
        assertFalse(find(edited).containsKey("ownerId"));
    }

    @Test
    void afterARollbackANewApprovalIsNeeded() throws Exception {
        record("/uploads/" + file(), alice);
        OwnershipMigration migration = trusting();
        Path backup = backup(migration);
        String plan = migration.plan().id();
        migration.apply(plan, backup);
        migration.rollback(plan);

        assertRefused(() -> migration.apply(plan, backup));
        assertEquals(new Result(1, 0), migration.apply(migration.plan().id(), backup));
        assertRefused(() -> migration.rollback("wrong"));
    }

    @Test
    void theJournalHoldsNoSensitiveData() throws Exception {
        record(FORMER + "/" + file(), alice);
        record("C:/Patients/Jane Doe/night.edf", alice);
        applyAll(trusting());

        String journal = runs().find().into(new ArrayList<>()).toString()
                + database.getCollection("ownership_migration_entries").find().into(new ArrayList<>());
        assertTrue(journal.contains("VERIFIED"));
        for (String secret : List.of("Jane", "Patients", "Report", "@example", "uploads/", root.getFileName().toString())) {
            assertFalse(journal.contains(secret), secret);
        }
    }

    // Command line

    @Test
    void theToolOnlyReportsByDefault() throws Exception {
        variety();
        Map<String, List<Document>> before = snapshot();
        String orphan = file();
        Path report = root.resolve("report.tsv");

        Output output = tool("--uploads=" + uploads, "--former-uploads=" + FORMER, "--accept-user-lists",
                "--report=" + report);

        assertEquals(0, output.code(), output.text());
        assertEquals(before, snapshot());
        assertTrue(output.text().contains(trusting().plan().id()));
        assertTrue(output.text().contains("VERIFIED: 2"), output.text());
        assertFalse(output.text().contains("@example"));
        assertFalse(output.text().contains(orphan));
        assertTrue(Files.readString(report).contains(orphan));
    }

    @Test
    void theToolRunsTheWholeProcess() throws Exception {
        ObjectId id = record("/uploads/" + file(), alice);
        String folder = "--uploads=" + uploads;
        String trust = "--accept-user-lists";
        String backup = "--backup=" + root.resolve("cli.jsonl");
        String approve = "--approve=" + new OwnershipMigration(database, uploads, List.of(), true).plan().id();

        assertEquals(0, tool("backup", folder, backup).code());
        assertEquals(2, tool("apply", folder, trust, backup).code());
        assertEquals(2, tool("apply", folder, trust, approve).code());
        assertNull(find(id).get("status"));
        assertEquals(0, tool("apply", folder, trust, backup, approve).code());
        assertEquals("ACTIVE", find(id).get("status"));
        assertEquals(2, tool("rollback", folder).code());
        assertEquals(0, tool("rollback", folder, approve).code());
        assertNull(find(id).get("status"));
    }

    @Test
    void theToolNeverGuessesWhatToDo() {
        String folder = "--uploads=" + uploads;
        for (Map<String, String> environment : List.of(Map.of("MONGO_URI", uri),
                Map.of("MIGRATION_MONGO_URI", uri.substring(0, uri.lastIndexOf('/'))),
                Map.of("MIGRATION_MONGO_URI", "x"))) {
            assertEquals(2, tool(environment, folder).code());
        }
        assertEquals(2, tool().code());
        assertEquals(2, tool("aply", folder).code());
        assertEquals(2, tool(folder, "--aprove=x").code());
    }

    @Test
    void anUnexpectedErrorDoesNotRevealDetails() throws Exception {
        record("/uploads/" + file(), alice);
        Path existing = Files.writeString(root.resolve("existing.tsv"), "keep");

        Output output = tool("--uploads=" + uploads, "--report=" + existing);
        assertEquals(1, output.code());
        assertFalse(output.text().contains("existing"), output.text());
        assertEquals("keep", Files.readString(existing));

        // A record the driver cannot read as expected.
        users().insertOne(new Document("_id", "secret-user").append("files", "secret-value"));
        database.getCollection("ownership_migration_runs").insertOne(new Document("_id", "broken"));
        output = tool("rollback", "--uploads=" + uploads, "--approve=broken");
        assertEquals(1, output.code());
        assertFalse(output.text().contains("secret"), output.text());
    }

    // Helpers

    private record Output(int code, String text) {
    }

    private Output tool(String... arguments) {
        return tool(Map.of("MIGRATION_MONGO_URI", uri), arguments);
    }

    private static Output tool(Map<String, String> environment, String... arguments) {
        var out = new ByteArrayOutputStream();
        int code = OwnershipMigrationTool.run(arguments, environment,
                new PrintStream(out, true, StandardCharsets.UTF_8));
        return new Output(code, out.toString(StandardCharsets.UTF_8));
    }

    private OwnershipMigration trusting() {
        return new OwnershipMigration(database, uploads, List.of(FORMER), true);
    }

    private OwnershipMigration cautious() {
        return new OwnershipMigration(database, uploads, List.of(FORMER), false);
    }

    private Result applyAll(OwnershipMigration migration) throws IOException {
        return migration.apply(migration.plan().id(), backup(migration));
    }

    private Path backup(OwnershipMigration migration) throws IOException {
        Path target = root.resolve("backup.jsonl");
        Files.deleteIfExists(target);
        migration.backup(target);
        return target;
    }

    private static class Interrupted extends RuntimeException {
    }

    private interface Use {
        void run(OwnershipMigration migration);
    }

    /**
     * Runs with a database that stops working at the given write, either just
     * before it or just after it took effect.
     *
     * @return whether the interruption happened
     */
    private boolean interrupted(int failAt, boolean written, Use use) {
        int[] writes = {0};
        MongoDatabase failing = mock(MongoDatabase.class, delegatesTo(database));
        doAnswer(call -> failingCollection(database.getCollection(call.getArgument(0)), writes, failAt, written))
                .when(failing).getCollection(anyString());
        try {
            use.run(new OwnershipMigration(failing, uploads, List.of(FORMER), true));
            return false;
        } catch (Interrupted expected) {
            return true;
        }
    }

    @SuppressWarnings("unchecked")
    private static MongoCollection<Document> failingCollection(MongoCollection<Document> real, int[] writes,
                                                               int failAt, boolean written) {
        MongoCollection<Document> collection = mock(MongoCollection.class, delegatesTo(real));
        Answer<Object> write = call -> {
            boolean fail = ++writes[0] == failAt;
            if (fail && !written) {
                throw new Interrupted();
            }
            Object result = delegatesTo(real).answer(call);
            if (fail) {
                throw new Interrupted();
            }
            return result;
        };
        doAnswer(write).when(collection).updateOne(any(Bson.class), any(Bson.class));
        doAnswer(write).when(collection).insertOne(any());
        doAnswer(write).when(collection).insertMany(anyList());
        doAnswer(write).when(collection).deleteMany(any());
        return collection;
    }

    /** Two verified records and four that cannot be resolved. */
    private void variety() throws IOException {
        record("/uploads/" + file(), alice);
        record(FORMER + "/" + file(), bob);
        record("/uploads/" + file());
        record("/uploads/" + file(), alice, bob);
        record("/uploads/1500000000000.npy", alice);
        set(record("/uploads/" + file(), alice), "status", "ACTIVE");
    }

    private void assertFullyMigrated() {
        assertEquals(6, files().countDocuments());
        assertEquals(4, files().countDocuments(new Document("status", "QUARANTINED")));
        assertEquals(2, files().countDocuments(
                new Document("status", "ACTIVE").append("ownerId", new Document("$ne", null))));
    }

    private void assertNothingMigrated() {
        assertEquals(0, files().countDocuments(new Document("status", new Document("$ne", null))));
    }

    private void reset() {
        database.drop();
        alice = user("alice");
        bob = user("bob");
    }

    private ObjectId user(String name) {
        ObjectId id = new ObjectId();
        users().insertOne(new Document("_id", id).append("email", name + "@example.test").append("files", List.of()));
        return id;
    }

    private String file() throws IOException {
        String name = nextName++ + ".npy";
        Files.writeString(uploads.resolve(name), "synthetic");
        return name;
    }

    private ObjectId record(String path, ObjectId... listedBy) {
        ObjectId id = new ObjectId();
        files().insertOne(new Document("_id", id).append("path", path).append("report", "Report")
                .append("predictions", List.of(0, 2)));
        for (ObjectId user : listedBy) {
            users().updateOne(new Document("_id", user), new Document("$push", new Document("files", id)));
        }
        return id;
    }

    private void analysis(ObjectId recording, ObjectId user) {
        database.getCollection("analyses").insertOne(new Document("recordingId", recording).append("userId", user));
    }

    private void set(ObjectId id, String field, Object value) {
        files().updateOne(new Document("_id", id), new Document("$set", new Document(field, value)));
    }

    private void assertReason(Reason expected, ObjectId... ids) {
        Map<Object, Reason> reasons = trusting().plan().decisions().stream()
                .collect(Collectors.toMap(Decision::recordId, Decision::reason));
        for (ObjectId id : ids) {
            assertEquals(expected, reasons.get(id), String.valueOf(find(id).get("path")));
        }
    }

    private static long count(Plan plan, Reason reason) {
        return plan.decisions().stream().filter(decision -> decision.reason() == reason).count();
    }

    private interface Action {
        void run() throws Exception;
    }

    private static void assertRefused(Action action) {
        assertThrows(MigrationRefusedException.class, action::run);
    }

    /** Everything except the migration's own journal. */
    private Map<String, List<Document>> snapshot() {
        Map<String, List<Document>> contents = new TreeMap<>();
        for (String name : List.of("files", "users", "analyses")) {
            contents.put(name, database.getCollection(name).find().sort(new Document("_id", 1)).into(new ArrayList<>()));
        }
        return contents;
    }

    private List<String> listing() throws IOException {
        try (var paths = Files.list(uploads)) {
            return paths.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    private Document find(ObjectId id) {
        return files().find(new Document("_id", id)).first();
    }

    private MongoCollection<Document> files() {
        return database.getCollection("files");
    }

    private MongoCollection<Document> users() {
        return database.getCollection("users");
    }

    private MongoCollection<Document> runs() {
        return database.getCollection("ownership_migration_runs");
    }
}
