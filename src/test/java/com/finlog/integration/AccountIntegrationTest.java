package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class AccountIntegrationTest extends IntegrationTestBase {

    @Test
    void deletingTheAccountRemovesEverythingAndEndsEverySession() throws Exception {
        Session me = register();
        insertTransaction(me.userId(), "NGN", "100", "100", "1");
        insertInsight(me.userId());
        call(HttpMethod.PUT, "/settings/notifications", me, notificationBody()).andExpect(status().isOk());
        raw("/profile/avatar", me, "image/jpeg", jpeg(600)).andExpect(status().isOk());
        String key = jdbc.queryForObject("select avatar_key from profiles where user_id = ?", String.class, me.userId());
        Path file = AVATAR_DIR.resolve(key + ".jpg");
        assertThat(file).exists();

        call(HttpMethod.DELETE, "/account", me, Map.of("password", "password123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        for (String table : new String[] {"users", "profiles", "transactions", "insights", "notification_settings",
            "refresh_tokens", "email_tokens"}) {
            assertThat(count(table, me.userId())).as(table).isZero();
        }
        assertThat(file).doesNotExist();
        call(HttpMethod.GET, "/profile", me).andExpect(status().isUnauthorized());
        call(HttpMethod.POST, "/auth/refresh", (String) null, Map.of("refreshToken", me.refreshToken()))
                .andExpect(status().isUnauthorized());
        call(HttpMethod.POST, "/auth/login", (String) null, Map.of("email", me.email(), "password", "password123"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordDeletesNothing() throws Exception {
        Session me = register();

        call(HttpMethod.DELETE, "/account", me, Map.of("password", "nope")).andExpect(status().isBadRequest());
        call(HttpMethod.DELETE, "/account", me, Map.of("confirm", "DELETE")).andExpect(status().isBadRequest());

        assertThat(count("users", me.userId())).isEqualTo(1);
    }

    @Test
    void googleOnlyAccountConfirmsWithTheWordDelete() throws Exception {
        Session me = register();
        jdbc.update("update users set password_hash = null where id = ?", me.userId());

        call(HttpMethod.DELETE, "/account", me, Map.of("confirm", "nope")).andExpect(status().isBadRequest());
        assertThat(count("users", me.userId())).isEqualTo(1);

        call(HttpMethod.DELETE, "/account", me, Map.of("confirm", "DELETE")).andExpect(status().isOk());
        assertThat(count("users", me.userId())).isZero();
    }

    static Object notificationBody() {
        return Map.of(
                "daily", Map.of("on", true, "time", "20:00"),
                "budget", Map.of("on", true, "at", 80),
                "weekly", Map.of("on", true, "day", "Sunday"),
                "coach", Map.of("on", true),
                "email", Map.of("on", false));
    }
}
