package com.finlog.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class JwtSecretGuardTest {

    @Test
    void rejectsMissingSecret() {
        assertThatThrownBy(() -> JwtSecretGuard.validate(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> JwtSecretGuard.validate("  ")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsDevDefault() {
        assertThatThrownBy(() -> JwtSecretGuard.validate(JwtSecretGuard.DEV_DEFAULT_SECRET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("development default");
    }

    @Test
    void rejectsShortSecret() {
        assertThatThrownBy(() -> JwtSecretGuard.validate("too-short"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least");
    }

    @Test
    void acceptsStrongSecret() {
        assertThatCode(() -> JwtSecretGuard.validate("k3J9xQ2mZpL7vB4nR8sT1wY6uC0aE5hG+dF/iO=="))
                .doesNotThrowAnyException();
    }
}
