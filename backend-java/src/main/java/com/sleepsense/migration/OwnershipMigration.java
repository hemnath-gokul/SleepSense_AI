package com.sleepsense.migration;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoCursor;
import com.mongodb.client.MongoDatabase;
import com.sleepsense.files.UploadService;
import org.bson.Document;
import org.bson.json.JsonMode;
import org.bson.json.JsonWriterSettings;
import org.bson.types.ObjectId;

/**
 * Gives recordings saved before ownership existed an owner, or quarantines them.
 *
 * <p>Only {@link OwnershipMigrationTool} uses this class; the application never
 * runs it. It works on raw documents so a rollback can restore exactly what was
 * there. No recording file is ever changed, moved or deleted.</p>
 */
public class OwnershipMigration {

    public enum Category { VERIFIED, AMBIGUOUS, CONFLICTING, MISSING_FILE }

    public enum Reason {
        VERIFIED(Category.VERIFIED),
        NO_REFERENCE(Category.AMBIGUOUS),
        /** One user lists it, but old lists could be written without signing in. */
        UNTRUSTED_REFERENCE(Category.AMBIGUOUS),
        UNEXPECTED_STATE(Category.AMBIGUOUS),
        OUTSIDE_UPLOAD_DIRECTORY(Category.AMBIGUOUS),
        SEVERAL_USERS(Category.CONFLICTING),
        OTHER_OWNER_RECORDED(Category.CONFLICTING),
        OTHER_USERS_ANALYSIS(Category.CONFLICTING),
        SHARED_FILE(Category.CONFLICTING),
        MISSING_FILE(Category.MISSING_FILE);

        private final Category category;

        Reason(Category category) {
            this.category = category;
        }

        public Category category() {
            return category;
        }
    }

    /** Owner and storage key are set only for {@link Reason#VERIFIED}; everything else is quarantined. */
    public record Decision(Object recordId, Reason reason, ObjectId ownerId, String storageKey) {
    }

    public record Plan(String id, List<Decision> decisions, List<String> unregisteredFiles) {
    }

    /** @param leftAlone records that changed in the meantime and were not touched */
    public record Result(int changed, int leftAlone) {
    }

    private static final String RUNS = "ownership_migration_runs";
    private static final String ENTRIES = "ownership_migration_entries";
    /** On a migrated record: the run that changed it, and its path if that was rewritten. */
    private static final String MARKER = "ownershipMigration";
    private static final String OLD_PATH = "pathBeforeMigration";
    private static final JsonWriterSettings EXACT_JSON =
            JsonWriterSettings.builder().outputMode(JsonMode.EXTENDED).build();

    private final MongoDatabase database;
    private final Path uploads;
    private final Set<String> knownFolders = new HashSet<>();
    private final boolean acceptUserLists;

    /**
     * @param formerUploads earlier locations of the same upload folder, as written in old records
     * @param acceptUserLists the operator vouches that users' recording lists were
     *                        only ever written by signed-in users
     */
    public OwnershipMigration(MongoDatabase database, Path uploads, List<String> formerUploads,
                              boolean acceptUserLists) {
        this.database = database;
        this.uploads = uploads.toAbsolutePath().normalize();
        this.acceptUserLists = acceptUserLists;
        knownFolders.add("/uploads");
        knownFolders.add(withSlashes(this.uploads.toString()));
        formerUploads.forEach(folder -> knownFolders.add(withSlashes(folder).replaceAll("/+$", "")));
    }

    /** Reads only. The id changes whenever the evidence, settings or outcome would. */
    public Plan plan() {
        requireUploadFolder();
        Map<String, Set<ObjectId>> listedBy = new HashMap<>();
        for (Document user : database.getCollection("users").find().projection(new Document("files", 1))) {
            if (user.get("_id") instanceof ObjectId userId && user.get("files") instanceof List<?> listed) {
                listed.stream().filter(Objects::nonNull).forEach(recording ->
                        listedBy.computeIfAbsent(idText(recording), key -> new HashSet<>()).add(userId));
            }
        }
        Map<String, Set<String>> analysedFor = new HashMap<>();
        for (Document analysis : database.getCollection("analyses").find()
                .projection(new Document("recordingId", 1).append("userId", 1))) {
            analysedFor.computeIfAbsent(idText(analysis.get("recordingId")), key -> new HashSet<>())
                    .add(idText(analysis.get("userId")));
        }

        List<Document> candidates = new ArrayList<>();
        Map<String, Integer> recordsPerFile = new HashMap<>();
        for (Document record : files().find().sort(new Document("_id", 1)).projection(new Document("path", 1)
                .append("storageKey", 1).append("ownerId", 1).append("status", 1))) {
            Set<String> names = new HashSet<>();
            for (String field : List.of("path", "storageKey")) {
                names.add(fileName(text(record, field)).toLowerCase(Locale.ROOT));
            }
            names.forEach(name -> recordsPerFile.merge(name, 1, Integer::sum));
            if (isUnresolved(record)) {
                candidates.add(record);
            }
        }

        List<Decision> decisions = candidates.stream().map(record -> {
            String id = idText(record.get("_id"));
            return decide(record, listedBy.getOrDefault(id, Set.of()), analysedFor.getOrDefault(id, Set.of()),
                    recordsPerFile);
        }).toList();

        Set<String> unregistered = new TreeSet<>();
        try (var stored = Files.list(uploads)) {
            stored.map(path -> path.getFileName().toString())
                    .filter(name -> !recordsPerFile.containsKey(name.toLowerCase(Locale.ROOT)))
                    .forEach(unregistered::add);
        } catch (IOException error) {
            throw new MigrationRefusedException("The upload folder could not be read");
        }
        return new Plan(planId(decisions), decisions, List.copyOf(unregistered));
    }

    /** Saves the {@code files} collection, the only existing data this migration changes. */
    public void backup(Path target) {
        requireUploadFolder();
        Path file = target.toAbsolutePath().normalize();
        try {
            if (file.getParent().toRealPath().startsWith(uploads.toRealPath())) {
                throw new MigrationRefusedException("The backup must not be stored in the upload folder");
            }
            try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                for (Document record : files().find().sort(new Document("_id", 1))) {
                    out.write(record.toJson(EXACT_JSON));
                    out.write('\n');
                }
            }
        } catch (FileAlreadyExistsException error) {
            throw new MigrationRefusedException("The backup file already exists");
        } catch (IOException error) {
            throw new MigrationRefusedException("The backup could not be written");
        }
        verify(file);
    }

    /**
     * Carries out a plan, or continues one that was interrupted.
     *
     * @param approvedPlan the id shown by the dry run that was reviewed
     * @param backup a backup of exactly the current records
     */
    public Result apply(String approvedPlan, Path backup) {
        Document run = approvedPlan == null ? null : runs().find(new Document("_id", approvedPlan)).first();
        String state = run == null ? "PREPARING" : run.getString("state");
        switch (state) {
            case "COMPLETED" -> {
                return new Result(0, 0);
            }
            case "PREPARING" -> prepare(approvedPlan, backup, run == null);
            case "APPLYING" -> {
                requireSame(run, "uploadsSha256", uploads.toString());
                requireSame(run, "settingsSha256", settings());
                if (!run.getString("backupSha256").equals(sha256(backup))) {
                    throw new MigrationRefusedException("This is not the backup the interrupted run started with");
                }
            }
            default -> throw new MigrationRefusedException("This plan was rolled back. Review and approve a new one");
        }

        Map<Object, Decision> current = new HashMap<>();
        plan().decisions().forEach(decision -> current.put(decision.recordId(), decision));
        int changed = 0;
        int leftAlone = 0;
        for (Document entry : entries(approvedPlan, "PLANNED")) {
            Object id = entry.get("recordId");
            boolean done = files().find(new Document("_id", id).append(MARKER, approvedPlan)).first() != null;
            if (!done) {
                Decision decision = current.get(id);
                done = decision != null && sameAs(entry, decision) && change(approvedPlan, decision);
            }
            setState(entries(), entry.get("_id"), done ? "APPLIED" : "LEFT_ALONE");
            if (done) {
                changed++;
            } else {
                leftAlone++;
            }
        }
        setState(runs(), approvedPlan, "COMPLETED");
        return new Result(changed, leftAlone);
    }

    /** Restores migrated records, except any that were changed after the migration. */
    public Result rollback(String approvedPlan) {
        Document run = approvedPlan == null ? null : runs().find(new Document("_id", approvedPlan)).first();
        if (run == null) {
            throw new MigrationRefusedException("There is no migration with this plan id");
        }
        if (run.getString("state").equals("ROLLED_BACK")) {
            return new Result(0, 0);
        }
        requireSame(run, "uploadsSha256", uploads.toString());
        if (!run.getString("state").equals("PREPARING")) {
            setState(runs(), approvedPlan, "ROLLING_BACK");
        }
        int changed = 0;
        int leftAlone = 0;
        for (Document entry : entries(approvedPlan, "PLANNED", "APPLIED")) {
            boolean restored = restore(approvedPlan, entry);
            boolean original = restored || isOriginal(entry);
            setState(entries(), entry.get("_id"), original ? "ROLLED_BACK" : "CONFLICT");
            changed += restored ? 1 : 0;
            leftAlone += original ? 0 : 1;
        }
        setState(runs(), approvedPlan, "ROLLED_BACK");
        return new Result(changed, leftAlone);
    }

    // Deciding

    private static boolean isUnresolved(Document record) {
        Object status = record.get("status");
        return status == null
                || (record.get("ownerId") == null && !status.equals("QUARANTINED") && !status.equals("DELETING"));
    }

    private Decision decide(Document record, Set<ObjectId> listedBy, Set<String> analysedFor,
                            Map<String, Integer> recordsPerFile) {
        Object id = record.get("_id");
        Object recordedOwner = record.get("ownerId");
        ObjectId owner = listedBy.size() == 1 ? listedBy.iterator().next() : null;
        String key = storageKey(record);
        Reason reason;
        if (!(id instanceof ObjectId) || record.get("status") != null) {
            reason = Reason.UNEXPECTED_STATE;
        } else if (listedBy.size() > 1) {
            reason = Reason.SEVERAL_USERS;
        } else if (recordedOwner != null && owner != null && !recordedOwner.equals(owner)) {
            reason = Reason.OTHER_OWNER_RECORDED;
        } else if (owner != null && !Set.of(owner.toHexString()).containsAll(analysedFor)) {
            reason = Reason.OTHER_USERS_ANALYSIS;
        } else if (key == null) {
            reason = Reason.OUTSIDE_UPLOAD_DIRECTORY;
        } else if (recordsPerFile.get(key.toLowerCase(Locale.ROOT)) > 1) {
            reason = Reason.SHARED_FILE;
        } else if (!Files.isRegularFile(uploads.resolve(key), LinkOption.NOFOLLOW_LINKS)) {
            reason = Reason.MISSING_FILE;
        } else if (owner == null) {
            reason = Reason.NO_REFERENCE;
        } else if (!acceptUserLists) {
            reason = Reason.UNTRUSTED_REFERENCE;
        } else {
            reason = Reason.VERIFIED;
        }
        boolean verified = reason == Reason.VERIFIED;
        return new Decision(id, reason, verified ? owner : null, verified ? key : null);
    }

    /** The file's name if the recorded path is directly inside a known upload folder, otherwise null. */
    private String storageKey(Document record) {
        String path = withSlashes(text(record, "path"));
        String name = fileName(path);
        String recorded = text(record, "storageKey");
        boolean known = path.length() > name.length()
                && knownFolders.contains(path.substring(0, path.length() - name.length() - 1));
        return known && UploadService.isStorageKey(name) && (recorded.isEmpty() || recorded.equals(name))
                ? name : null;
    }

    private String planId(List<Decision> decisions) {
        StringBuilder content = new StringBuilder(database.getName()).append('\n').append(settings()).append('\n')
                // A rolled back plan must be reviewed again, even if nothing else changed.
                .append(runs().countDocuments(new Document("state", new Document("$ne", "PREPARING")))).append('\n');
        decisions.forEach(decision -> content.append(decision).append('\n'));
        return sha256(content.toString()).substring(0, 16);
    }

    // Applying

    private void prepare(String approvedPlan, Path backup, boolean isNew) {
        verify(backup);
        Document unfinished = runs().find(new Document("state",
                new Document("$in", List.of("APPLYING", "ROLLING_BACK")))).first();
        if (unfinished != null) {
            throw new MigrationRefusedException("Finish or roll back the unfinished run first: " + unfinished.get("_id"));
        }
        Plan plan = plan();
        if (!plan.id().equals(approvedPlan)) {
            throw new MigrationRefusedException("The approved plan does not match the current data and settings. "
                    + "Run the dry run again and review it");
        }
        if (isNew) {
            runs().insertOne(new Document("_id", approvedPlan).append("state", "PREPARING")
                    .append("backupSha256", sha256(backup)).append("uploadsSha256", sha256(uploads.toString()))
                    .append("settingsSha256", sha256(settings())).append("startedAt", Date.from(Instant.now())));
        }
        entries().deleteMany(new Document("run", approvedPlan));
        Map<Object, Document> originals = new HashMap<>();
        files().find().projection(new Document("ownerId", 1).append("status", 1).append("storageKey", 1))
                .forEach(record -> originals.put(record.get("_id"), record));
        List<Document> planned = plan.decisions().stream().map(decision -> {
            // A rewritten path stays on the record itself, because old paths can contain personal names.
            Document before = new Document(originals.get(decision.recordId()));
            before.remove("_id");
            if (decision.reason() != Reason.VERIFIED) {
                before.remove("storageKey");
            }
            return new Document("run", approvedPlan).append("recordId", decision.recordId())
                    .append("state", "PLANNED").append("reason", decision.reason().name())
                    .append("ownerId", decision.ownerId()).append("storageKey", decision.storageKey())
                    .append("before", before);
        }).toList();
        if (!planned.isEmpty()) {
            entries().insertMany(planned);
        }
        setState(runs(), approvedPlan, "APPLYING");
    }

    private static boolean sameAs(Document entry, Decision decision) {
        return decision.reason().name().equals(entry.getString("reason"))
                && Objects.equals(decision.ownerId(), entry.get("ownerId"))
                && Objects.equals(decision.storageKey(), entry.get("storageKey"));
    }

    /** Changes the record only if it is still exactly as it was when the decision was made. */
    private boolean change(String run, Decision decision) {
        Document record = files().find(new Document("_id", decision.recordId())).first();
        if (record == null || !isUnresolved(record)) {
            return false;
        }
        Document unchanged = new Document("_id", decision.recordId());
        for (String field : List.of("ownerId", "status", "storageKey", "path")) {
            unchanged.append(field, record.containsKey(field)
                    ? record.get(field) : new Document("$exists", false));
        }
        Document values = new Document(MARKER, run);
        if (decision.reason() == Reason.VERIFIED) {
            if (!decision.storageKey().equals(storageKey(record))) {
                return false;
            }
            values.append("status", "ACTIVE").append("ownerId", decision.ownerId())
                    .append("storageKey", decision.storageKey())
                    .append("path", target(decision.storageKey())).append(OLD_PATH, record.get("path"));
        } else {
            values.append("status", "QUARANTINED");
        }
        return files().updateOne(unchanged, new Document("$set", values)).getModifiedCount() == 1;
    }

    // Rolling back

    private boolean restore(String run, Document entry) {
        Document migrated = new Document("_id", entry.get("recordId")).append(MARKER, run);
        Document remove = new Document(MARKER, "");
        Document update = new Document();
        Document before = entry.get("before", Document.class);
        if (Reason.VERIFIED.name().equals(entry.getString("reason"))) {
            String key = entry.getString("storageKey");
            migrated.append("status", "ACTIVE").append("ownerId", entry.get("ownerId"))
                    .append("storageKey", key).append("path", target(key));
            update.append("$rename", new Document(OLD_PATH, "path"));
            if (!before.containsKey("ownerId")) {
                remove.append("ownerId", "");
            }
            if (!before.containsKey("storageKey")) {
                remove.append("storageKey", "");
            }
        } else {
            // Releasing a quarantined record means giving it an owner, which must survive.
            migrated.append("status", "QUARANTINED").append("ownerId", before.containsKey("ownerId")
                    ? before.get("ownerId") : new Document("$exists", false));
        }
        if (!before.containsKey("status")) {
            remove.append("status", "");
        }
        if (!before.isEmpty()) {
            update.append("$set", before);
        }
        return files().updateOne(migrated, update.append("$unset", remove)).getModifiedCount() == 1;
    }

    /** True when the record was never changed, or was restored just before an interruption. */
    private boolean isOriginal(Document entry) {
        Document record = files().find(new Document("_id", entry.get("recordId"))).first();
        if (record == null || record.containsKey(MARKER)) {
            return false;
        }
        Document before = entry.get("before", Document.class);
        return Objects.equals(record.get("ownerId"), before.get("ownerId"))
                && Objects.equals(record.get("status"), before.get("status"));
    }

    // Backup checks

    /** Every line must be one current record, in order, with nothing missing or added. */
    private void verify(Path backup) {
        if (backup == null || !Files.isRegularFile(backup)) {
            throw new MigrationRefusedException("A backup file is required");
        }
        boolean matches;
        try (BufferedReader lines = Files.newBufferedReader(backup, StandardCharsets.UTF_8);
             MongoCursor<Document> records = files().find().sort(new Document("_id", 1)).iterator()) {
            matches = true;
            while (matches && records.hasNext()) {
                String line = lines.readLine();
                matches = line != null && Document.parse(line).equals(records.next());
            }
            matches = matches && lines.readLine() == null;
        } catch (IOException | org.bson.json.JsonParseException | org.bson.BsonInvalidOperationException error) {
            matches = false;
        }
        if (!matches) {
            throw new MigrationRefusedException("The backup does not match the current records. Make a new one");
        }
    }

    /** Other settings would make untouched records look changed, and the run would end too early. */
    private static void requireSame(Document run, String field, String value) {
        if (!sha256(value).equals(run.getString(field))) {
            throw new MigrationRefusedException("Use the same settings this migration was started with");
        }
    }

    private String settings() {
        return uploads + "\n" + new TreeSet<>(knownFolders) + "\n" + acceptUserLists;
    }

    private static String sha256(String value) {
        return HexFormat.of().formatHex(digest().digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static String sha256(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            throw new MigrationRefusedException("A backup file is required");
        }
        MessageDigest digest = digest();
        try (var in = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            for (int read = in.read(buffer); read > 0; read = in.read(buffer)) {
                digest.update(buffer, 0, read);
            }
        } catch (IOException error) {
            throw new MigrationRefusedException("The backup could not be read");
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    // Small helpers

    private void requireUploadFolder() {
        // Otherwise every recording would look as if its file were missing.
        if (!Files.isDirectory(uploads)) {
            throw new MigrationRefusedException("The upload folder does not exist");
        }
    }

    /** The same form {@link UploadService} records for new uploads. */
    private String target(String storageKey) {
        return withSlashes(uploads.resolve(storageKey).toString());
    }

    private List<Document> entries(String run, String... states) {
        return entries().find(new Document("run", run).append("state", new Document("$in", Arrays.asList(states))))
                .sort(new Document("recordId", 1)).into(new ArrayList<>());
    }

    private static void setState(MongoCollection<Document> collection, Object id, String state) {
        collection.updateOne(new Document("_id", id), new Document("$set",
                new Document("state", state).append("updatedAt", Date.from(Instant.now()))));
    }

    private MongoCollection<Document> files() {
        return database.getCollection("files");
    }

    private MongoCollection<Document> runs() {
        return database.getCollection(RUNS);
    }

    private MongoCollection<Document> entries() {
        return database.getCollection(ENTRIES);
    }

    /** Old code stored some ids as text. */
    private static String idText(Object id) {
        return String.valueOf(id).toLowerCase(Locale.ROOT);
    }

    private static String text(Document record, String field) {
        return record.get(field) instanceof String value ? value : "";
    }

    private static String withSlashes(String path) {
        return path.replace('\\', '/');
    }

    private static String fileName(String path) {
        String normal = withSlashes(path);
        return normal.substring(normal.lastIndexOf('/') + 1);
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
