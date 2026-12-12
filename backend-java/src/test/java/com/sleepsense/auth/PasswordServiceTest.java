package com.sleepsense.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sleepsense.common.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class PasswordServiceTest {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @Test
    void encodesNewPasswordsWithBcrypt() {
        PasswordService service = service(false);

        String hash = service.encode("secret");

        assertTrue(PasswordService.isBcrypt(hash));
        assertNotEquals("secret", hash);
        assertTrue(service.matches("secret", hash));
        assertFalse(service.matches("wrong", hash));
    }

    @Test
    void acceptsLegacyPlaintextForParity() {
        PasswordService service = service(false);

        assertTrue(service.matches("legacy", "legacy"));
        assertFalse(service.matches("wrong", "legacy"));
        assertFalse(service.shouldMigrate("legacy"));
    }

    @Test
    void migratesPlaintextOnlyWhenFlagEnabled() {
        assertTrue(service(true).shouldMigrate("legacy"));
        assertFalse(service(true).shouldMigrate(encoder.encode("secret")));
    }

    private PasswordService service(boolean migrate) {
        AppProperties properties = new AppProperties(
                new AppProperties.Cors("*"),
                new AppProperties.Uploads("uploads"),
                new AppProperties.Security("", migrate),
                new AppProperties.RateLimit(10, 1, 20));
        return new PasswordService(encoder, properties);
    }
}
