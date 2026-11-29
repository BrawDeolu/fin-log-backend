package com.finlog.config;

import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Refuses to start a staging/production instance whose JWT secret is missing, too short, or still the
 * publicly visible development default (which would let anyone forge tokens).
 */
@Component
@Profile({"prod", "staging"})
public class JwtSecretGuard {

    static final String DEV_DEFAULT_SECRET =
            "dev-only-secret-change-me-please-this-must-be-at-least-32-bytes-long";
    static final int MIN_SECRET_BYTES = 32;

    public JwtSecretGuard(FinLogProperties properties) {
        validate(properties.jwt().secret());
    }

    static void validate(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT_SECRET must be set in staging/production.");
        }
        if (secret.equals(DEV_DEFAULT_SECRET)) {
            throw new IllegalStateException(
                    "JWT_SECRET is the built-in development default; set a unique random value "
                            + "(e.g. `openssl rand -base64 48`).");
        }
        if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT_SECRET must be at least " + MIN_SECRET_BYTES + " bytes long.");
        }
    }
}
