package com.sleepsense.common.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import javax.crypto.SecretKey;

import com.sleepsense.auth.IssuedToken;
import com.sleepsense.auth.JwtTokenService;
import com.sleepsense.user.UserDocument;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;

class JwtTokenServiceTest {

    private final JwtConfig config = new JwtConfig();
    private final JwtProperties jwtProperties = new JwtProperties("sleepsense", 1_800, 0);
    private final AppProperties appProperties = appProperties("test-secret-value");

    @Test
    void issuesTokenWithSubjectClaimsAndLifetime() {
        SecretKey key = config.jwtSecretKey(appProperties);
        JwtDecoder decoder = config.jwtDecoder(key, jwtProperties);
        Instant now = Instant.now();
        JwtTokenService service = new JwtTokenService(config.jwtEncoder(key), jwtProperties,
                Clock.fixed(now, ZoneOffset.UTC));
        UserDocument user = user("ada@example.com");

        IssuedToken issued = service.issue(user);
        Jwt jwt = decoder.decode(issued.token());

        assertEquals(user.getId().toHexString(), jwt.getSubject());
        assertEquals("ada@example.com", jwt.getClaimAsString("email"));
        assertEquals("Ada", jwt.getClaimAsString("name"));
        assertEquals("sleepsense", jwt.getClaimAsString("iss"));
        assertEquals(now.plusSeconds(1_800).getEpochSecond(), jwt.getExpiresAt().getEpochSecond());
        assertEquals(1_800, issued.expiresInSeconds());
    }

    @Test
    void rejectsExpiredTokens() {
        SecretKey key = config.jwtSecretKey(appProperties);
        JwtTokenService service = new JwtTokenService(config.jwtEncoder(key), jwtProperties,
                Clock.fixed(Instant.now().minusSeconds(7_200), ZoneOffset.UTC));
        JwtDecoder decoder = config.jwtDecoder(key, jwtProperties);

        String token = service.issue(user("ada@example.com")).token();

        assertThrows(JwtValidationException.class, () -> decoder.decode(token));
    }

    @Test
    void rejectsTokenSignedWithAnotherSecret() {
        SecretKey key = config.jwtSecretKey(appProperties);
        JwtTokenService service = new JwtTokenService(config.jwtEncoder(key), jwtProperties,
                Clock.systemUTC());
        String token = service.issue(user("ada@example.com")).token();

        SecretKey otherKey = config.jwtSecretKey(appProperties("another-secret-value"));
        JwtDecoder otherDecoder = config.jwtDecoder(otherKey, jwtProperties);

        assertThrows(JwtException.class, () -> otherDecoder.decode(token));
    }

    @Test
    void rejectsTokenFromAnotherIssuer() {
        SecretKey key = config.jwtSecretKey(appProperties);
        JwtTokenService service = new JwtTokenService(config.jwtEncoder(key), jwtProperties,
                Clock.systemUTC());
        String token = service.issue(user("ada@example.com")).token();

        JwtDecoder otherIssuerDecoder = config.jwtDecoder(key,
                new JwtProperties("not-sleepsense", 1_800, 0));

        assertThrows(JwtValidationException.class, () -> otherIssuerDecoder.decode(token));
    }

    @Test
    void ephemeralSecretStillProducesAWorkingKey() {
        SecretKey key = config.jwtSecretKey(appProperties(""));

        assertFalse(key.getEncoded().length == 0);
        assertEquals("HmacSHA256", key.getAlgorithm());
    }

    private static UserDocument user(String email) {
        UserDocument user = new UserDocument();
        user.setId(new ObjectId());
        user.setName("Ada");
        user.setEmail(email);
        user.setPassword("secret");
        user.setFiles(List.of());
        return user;
    }

    private static AppProperties appProperties(String secret) {
        return new AppProperties(
                new AppProperties.Cors("*"),
                new AppProperties.Uploads("uploads"),
                new AppProperties.Security(secret, false),
                new AppProperties.RateLimit(10, 1, 20));
    }
}
