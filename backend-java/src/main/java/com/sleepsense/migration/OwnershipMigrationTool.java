package com.sleepsense.migration;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.mongodb.ConnectionString;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.sleepsense.migration.OwnershipMigration.Category;
import com.sleepsense.migration.OwnershipMigration.Decision;
import com.sleepsense.migration.OwnershipMigration.Plan;
import com.sleepsense.migration.OwnershipMigration.Reason;
import com.sleepsense.migration.OwnershipMigration.Result;
import org.slf4j.LoggerFactory;

/** Runs the ownership migration by hand. See the README; the application never starts it. */
public final class OwnershipMigrationTool {

    private static final String DATABASE = "MIGRATION_MONGO_URI";
    private static final Set<String> COMMANDS = Set.of("dry-run", "backup", "apply", "rollback");
    private static final Set<String> OPTIONS =
            Set.of("--uploads", "--former-uploads", "--accept-user-lists", "--report", "--backup", "--approve");
    private static final String USAGE = """
            Commands (the default only reads and reports):
              dry-run   --uploads=DIR [--former-uploads=DIR]... [--accept-user-lists] [--report=NEW_FILE]
              backup    --uploads=DIR --backup=NEW_FILE
              apply     the dry-run settings, plus --backup=FILE --approve=PLAN_ID
              rollback  --uploads=DIR --approve=PLAN_ID
            Set MIGRATION_MONGO_URI to the database, including its name.""";

    private OwnershipMigrationTool() {
    }

    public static void main(String[] arguments) {
        // Without this the database driver prints whole records while debugging.
        ((Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).setLevel(Level.OFF);
        System.exit(run(arguments, System.getenv(), System.out));
    }

    /** @return 0 when done, 1 after an unexpected failure, 2 when refused */
    static int run(String[] arguments, Map<String, String> environment, PrintStream out) {
        try {
            execute(new Request(arguments), environment.get(DATABASE), out);
            return 0;
        } catch (MigrationRefusedException refused) {
            out.println("Refused: " + refused.getMessage());
            return 2;
        } catch (RuntimeException | IOException error) {
            // The message may contain addresses, paths or record contents.
            out.println("Failed: " + error.getClass().getSimpleName()
                    + ". If this was apply or rollback, run the same command again to continue.");
            return 1;
        }
    }

    private static void execute(Request request, String uri, PrintStream out) throws IOException {
        ConnectionString connection;
        try {
            connection = new ConnectionString(uri == null ? "" : uri);
        } catch (IllegalArgumentException error) {
            throw new MigrationRefusedException("Set " + DATABASE + " to the database to migrate");
        }
        if (connection.getDatabase() == null) {
            throw new MigrationRefusedException(DATABASE + " must include the database name");
        }
        try (MongoClient client = MongoClients.create(connection)) {
            MongoDatabase database = client.getDatabase(connection.getDatabase())
                    .withWriteConcern(WriteConcern.MAJORITY.withJournal(true));
            OwnershipMigration migration = new OwnershipMigration(database, request.path("--uploads"),
                    request.all("--former-uploads"), request.has("--accept-user-lists"));
            out.println("Database: " + database.getName());
            switch (request.command) {
                case "backup" -> {
                    migration.backup(request.path("--backup"));
                    out.println("Backup written and checked. It contains health data, so store it privately.");
                }
                case "apply" -> print(migration.apply(request.one("--approve"), request.path("--backup")), out);
                case "rollback" -> print(migration.rollback(request.one("--approve")), out);
                default -> report(migration.plan(), request, out);
            }
        }
    }

    private static void print(Result result, PrintStream out) {
        out.printf("Changed: %d%nLeft alone because they changed in the meantime: %d%n",
                result.changed(), result.leftAlone());
    }

    private static void report(Plan plan, Request request, PrintStream out) throws IOException {
        out.println("Dry run. Nothing was changed.");
        for (Category category : Category.values()) {
            out.println(category + ": " + plan.decisions().stream()
                    .filter(decision -> decision.reason().category() == category).count());
            for (Reason reason : Reason.values()) {
                long count = plan.decisions().stream().filter(decision -> decision.reason() == reason).count();
                if (reason.category() == category && count > 0 && !reason.name().equals(category.name())) {
                    out.println("  " + reason + ": " + count);
                }
            }
        }
        out.println("Files without a record (kept): " + plan.unregisteredFiles().size());
        out.println("Verified recordings would get an owner. All others would be quarantined.");
        if (request.has("--report")) {
            List<String> lines = new ArrayList<>();
            lines.add("item\treason");
            for (Decision decision : plan.decisions()) {
                lines.add(decision.recordId() + "\t" + decision.reason());
            }
            plan.unregisteredFiles().forEach(name -> lines.add(name.replaceAll("\\p{Cntrl}", "?") + "\tNO_RECORD"));
            Files.write(request.path("--report"), lines, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
        out.println("Plan id: " + plan.id());
    }

    /** Anything unknown is refused, so a typing mistake cannot change what runs. */
    private static final class Request {

        private final String command;
        private final Map<String, List<String>> options = new HashMap<>();

        private Request(String[] arguments) {
            boolean named = arguments.length > 0 && !arguments[0].startsWith("--");
            command = named ? arguments[0] : "dry-run";
            if (!COMMANDS.contains(command)) {
                throw new MigrationRefusedException("Unknown command.\n" + USAGE);
            }
            for (int index = named ? 1 : 0; index < arguments.length; index++) {
                String[] parts = arguments[index].split("=", 2);
                boolean isFlag = parts[0].equals("--accept-user-lists");
                if (!OPTIONS.contains(parts[0]) || isFlag != (parts.length == 1)) {
                    throw new MigrationRefusedException("Unknown or incomplete option.\n" + USAGE);
                }
                options.computeIfAbsent(parts[0], key -> new ArrayList<>()).add(isFlag ? "" : parts[1]);
            }
        }

        private boolean has(String option) {
            return options.containsKey(option);
        }

        private List<String> all(String option) {
            return options.getOrDefault(option, List.of());
        }

        private String one(String option) {
            List<String> values = all(option);
            if (values.size() != 1 || values.get(0).isBlank()) {
                throw new MigrationRefusedException(option + " is required once.\n" + USAGE);
            }
            return values.get(0);
        }

        private Path path(String option) {
            try {
                return Path.of(one(option));
            } catch (InvalidPathException error) {
                throw new MigrationRefusedException(option + " is not a valid path");
            }
        }
    }
}
