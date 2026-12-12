package com.sleepsense.common.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Typed view of the {@code app.*} configuration namespace.
 *
 * <p>Every nested block has a defensive default so the application still starts
 * when only a subset of environment variables is provided. Overloaded record
 * constructors keep older unit tests and embedders source-compatible while the
 * new security fields are added additively.</p>
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(Cors cors, Uploads uploads, Security security, RateLimit rateLimit) {

    public AppProperties {
        if (cors == null) {
            cors = new Cors("*");
        }
        if (uploads == null) {
            uploads = new Uploads("uploads");
        }
        if (security == null) {
            security = new Security("", false);
        }
        if (rateLimit == null) {
            rateLimit = new RateLimit(10, 1, 20);
        }
    }

    public record Cors(String allowedOrigins) {
        public Cors {
            if (allowedOrigins == null || allowedOrigins.isBlank()) {
                allowedOrigins = "*";
            }
        }
    }

    public record Uploads(String dir, long maxSizeMb, List<String> allowedExtensions, boolean publicRead) {

        public static final List<String> DEFAULT_EXTENSIONS =
                List.of(".sseeg", ".npy", ".edf", ".pt");

        @ConstructorBinding
        public Uploads {
            if (dir == null || dir.isBlank()) {
                dir = "uploads";
            }
            if (maxSizeMb <= 0) {
                maxSizeMb = 64;
            }
            if (allowedExtensions == null || allowedExtensions.isEmpty()) {
                allowedExtensions = DEFAULT_EXTENSIONS;
            } else {
                allowedExtensions = allowedExtensions.stream()
                        .filter(value -> value != null && !value.isBlank())
                        .map(Uploads::normaliseExtension)
                        .distinct()
                        .toList();
                if (allowedExtensions.isEmpty()) {
                    allowedExtensions = DEFAULT_EXTENSIONS;
                }
            }
        }

        /** Backwards-compatible constructor for tests and older callers. */
        public Uploads(String dir) {
            this(dir, 64, DEFAULT_EXTENSIONS, true);
        }

        public boolean allows(String extension) {
            return extension != null
                    && allowedExtensions.contains(normaliseExtension(extension));
        }

        private static String normaliseExtension(String value) {
            String trimmed = value.trim().toLowerCase();
            return trimmed.startsWith(".") ? trimmed : "." + trimmed;
        }
    }

    public record Security(String jwtSecret,
                           boolean migratePlaintextPasswords,
                           boolean legacyAuthRequired,
                           boolean requireStrongSecret) {

        @ConstructorBinding
        public Security {
        }

        /** Backwards-compatible constructor for tests and older callers. */
        public Security(String jwtSecret, boolean migratePlaintextPasswords) {
            this(jwtSecret, migratePlaintextPasswords, false, false);
        }
    }

    public record RateLimit(int authCapacity,
                            int authRefillMinutes,
                            int uploadCapacity,
                            boolean trustProxy) {

        @ConstructorBinding
        public RateLimit {
            if (authRefillMinutes <= 0) {
                authRefillMinutes = 1;
            }
        }

        /** Backwards-compatible constructor for tests and older callers. */
        public RateLimit(int authCapacity, int authRefillMinutes, int uploadCapacity) {
            this(authCapacity, authRefillMinutes, uploadCapacity, false);
        }
    }
}
