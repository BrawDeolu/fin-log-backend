package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class PasswordIntegrationTest extends IntegrationTestBase {

    private void login(String email, String password, int expected) throws Exception {
        call(HttpMethod.POST, "/auth/login", (String) null, Map.of("email", email, "password", password))
                .andExpect(status().is(expected));
    }

    @Test
    void forgotThenResetSignsInEndsOtherSessionsAndWorksOnlyOnce() throws Exception {
        Session me = register();

        call(HttpMethod.POST, "/auth/password/forgot", (String) null, Map.of("email", me.email()))
                .andExpect(status().isOk());
        String token = lastEmailedToken(me.email());

        call(HttpMethod.POST, "/auth/password/reset", (String) null, Map.of("token", token, "password", "brand-new-pass"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.email").value(me.email()));

        login(me.email(), "password123", 401);
        login(me.email(), "brand-new-pass", 200);
        call(HttpMethod.POST, "/auth/refresh", (String) null, Map.of("refreshToken", me.refreshToken()))
                .andExpect(status().isUnauthorized());
        call(HttpMethod.POST, "/auth/password/reset", (String) null, Map.of("token", token, "password", "another-pass1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("This link has expired. Ask for a new one."));
    }

    @Test
    void forgotIsQuietForUnknownEmailsAndRateLimitedForKnownOnes() throws Exception {
        call(HttpMethod.POST, "/auth/password/forgot", (String) null, Map.of("email", "nobody-" + System.nanoTime() + "@example.com"))
                .andExpect(status().isOk());
        verify(emailSender, never()).send(any(), any(), any());

        Session me = register();
        call(HttpMethod.POST, "/auth/password/forgot", (String) null, Map.of("email", me.email())).andExpect(status().isOk());
        call(HttpMethod.POST, "/auth/password/forgot", (String) null, Map.of("email", me.email()))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void resetConfirmsTheEmail() throws Exception {
        Session me = register();
        jdbc.update("update users set email_verified = false where id = ?", me.userId());

        call(HttpMethod.POST, "/auth/password/forgot", (String) null, Map.of("email", me.email())).andExpect(status().isOk());
        call(HttpMethod.POST, "/auth/password/reset", (String) null,
                        Map.of("token", lastEmailedToken(me.email()), "password", "brand-new-pass"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("select email_verified from users where id = ?", Boolean.class, me.userId())).isTrue();
    }

    @Test
    void resetRejectsAShortPasswordAndAnExpiredLink() throws Exception {
        Session me = register();
        call(HttpMethod.POST, "/auth/password/forgot", (String) null, Map.of("email", me.email())).andExpect(status().isOk());
        String token = lastEmailedToken(me.email());

        call(HttpMethod.POST, "/auth/password/reset", (String) null, Map.of("token", token, "password", "short"))
                .andExpect(status().isBadRequest());

        jdbc.update("update email_tokens set expires_at = now() - interval '1 minute' where user_id = ?", me.userId());
        call(HttpMethod.POST, "/auth/password/reset", (String) null, Map.of("token", token, "password", "brand-new-pass"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void changePasswordNeedsTheCurrentOne() throws Exception {
        Session me = register();

        call(HttpMethod.POST, "/auth/password", me, Map.of("currentPassword", "wrong", "newPassword", "brand-new-pass"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Your current password is wrong."));
        call(HttpMethod.POST, "/auth/password", me, Map.of("newPassword", "brand-new-pass"))
                .andExpect(status().isBadRequest());

        call(HttpMethod.POST, "/auth/password", me, Map.of("currentPassword", "password123", "newPassword", "brand-new-pass"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));
        login(me.email(), "brand-new-pass", 200);
        login(me.email(), "password123", 401);
    }

    @Test
    void changePasswordCanSignOutEveryOtherSession() throws Exception {
        Session phone = register();
        // a second sign-in = a second session
        String laptopRefresh = body(call(HttpMethod.POST, "/auth/login", (String) null,
                        Map.of("email", phone.email(), "password", "password123")))
                .get("refreshToken").asString();

        call(HttpMethod.POST, "/auth/password", phone,
                        Map.of("currentPassword", "password123", "newPassword", "brand-new-pass",
                                "refreshToken", phone.refreshToken()))
                .andExpect(status().isOk());

        call(HttpMethod.POST, "/auth/refresh", (String) null, Map.of("refreshToken", laptopRefresh))
                .andExpect(status().isUnauthorized());
        call(HttpMethod.POST, "/auth/refresh", (String) null, Map.of("refreshToken", phone.refreshToken()))
                .andExpect(status().isOk());
    }

    @Test
    void withoutARefreshTokenOtherSessionsAreLeftAlone() throws Exception {
        Session phone = register();
        String laptopRefresh = body(call(HttpMethod.POST, "/auth/login", (String) null,
                        Map.of("email", phone.email(), "password", "password123")))
                .get("refreshToken").asString();

        call(HttpMethod.POST, "/auth/password", phone,
                        Map.of("currentPassword", "password123", "newPassword", "brand-new-pass"))
                .andExpect(status().isOk());

        call(HttpMethod.POST, "/auth/refresh", (String) null, Map.of("refreshToken", laptopRefresh))
                .andExpect(status().isOk());
    }

    @Test
    void googleOnlyAccountCanSetAFirstPassword() throws Exception {
        Session me = register();
        jdbc.update("update users set password_hash = null, google_id = ? where id = ?", "g-" + me.userId(), me.userId());
        call(HttpMethod.GET, "/auth/me", me).andExpect(jsonPath("$.hasPassword").value(false));

        call(HttpMethod.POST, "/auth/password", me, Map.of("newPassword", "first-password"))
                .andExpect(status().isOk());

        call(HttpMethod.GET, "/auth/me", me).andExpect(jsonPath("$.hasPassword").value(true));
        login(me.email(), "first-password", 200);
    }
}
