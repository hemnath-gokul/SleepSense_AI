package com.sleepsense.support;

import java.util.UUID;

import com.mongodb.ConnectionString;
import com.mongodb.ServerAddress;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.MongoDBContainer;

/**
 * Gives each integration test class its own empty database.
 *
 * <p>Uses a disposable container. Without Docker, point {@value #VARIABLE} at a
 * throwaway {@code mongod}. Only a loopback address on a port other than 27017
 * is accepted, so tests can never reach a developer's real database.</p>
 */
public final class TestMongo {

    static final String VARIABLE = "SLEEPSENSE_TEST_MONGO_URI";
    private static MongoDBContainer container;

    private TestMongo() {
    }

    /** Used by {@code @EnabledIf}; tests are skipped when there is no safe database. */
    public static boolean available() {
        return configured() != null || DockerClientFactory.instance().isDockerAvailable();
    }

    public static void register(DynamicPropertyRegistry registry) {
        String database = newName();
        registry.add("spring.data.mongodb.uri", () -> server() + "/" + database);
    }

    /** A connection string for a new, empty database, for tests that do not start Spring. */
    public static String newDatabase() {
        return server() + "/" + newName();
    }

    private static String newName() {
        return "sleepsense_test_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static synchronized String server() {
        String configured = configured();
        if (configured != null) {
            return requireThrowaway(configured);
        }
        if (container == null) {
            container = new MongoDBContainer("mongo:7.0");
            container.start();
        }
        return container.getConnectionString();
    }

    static String requireThrowaway(String uri) {
        ConnectionString parsed = new ConnectionString(uri);
        boolean safe = !parsed.isSrvProtocol() && parsed.getDatabase() == null
                && parsed.getHosts().stream().map(ServerAddress::new).allMatch(host ->
                        (host.getHost().equals("127.0.0.1") || host.getHost().equals("localhost"))
                                && host.getPort() != 27017);
        if (!safe) {
            throw new IllegalStateException(VARIABLE + " must be a loopback server with no database name, "
                    + "on a port other than 27017");
        }
        return uri;
    }

    private static String configured() {
        String value = System.getenv(VARIABLE);
        return value == null || value.isBlank() ? null : value;
    }
}
