package com.sleepsense.auth;

import java.util.Objects;

import com.sleepsense.common.config.AppProperties;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Central password policy.
 *
 * <p>Legacy users may still have plaintext passwords in MongoDB. Login accepts
 * them for parity; when {@code MIGRATE_PLAINTEXT_PASSWORDS=true} a successful
 * login is transparently upgraded to BCrypt. New registrations are always
 * hashed.</p>
 */
@Service
public class PasswordService {

    private final PasswordEncoder passwordEncoder;
    private final AppProperties properties;

    public PasswordService(PasswordEncoder passwordEncoder, AppProperties properties) {
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
    }

    public String encode(String rawPassword) {
        return passwordEncoder.encode(rawPassword);
    }

    public boolean matches(String rawPassword, String storedPassword) {
        if (rawPassword == null || storedPassword == null) {
            return false;
        }
        if (isBcrypt(storedPassword)) {
            return passwordEncoder.matches(rawPassword, storedPassword);
        }
        return Objects.equals(rawPassword, storedPassword);
    }

    public boolean shouldMigrate(String storedPassword) {
        return !isBcrypt(storedPassword) && properties.security().migratePlaintextPasswords();
    }

    public static boolean isBcrypt(String value) {
        return value != null
                && (value.startsWith("$2a$") || value.startsWith("$2b$") || value.startsWith("$2y$"));
    }
}
