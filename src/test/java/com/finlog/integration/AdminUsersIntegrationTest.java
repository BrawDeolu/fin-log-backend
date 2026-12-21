package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** U1 list, U2 detail (and the privacy rule), U3 actions. */
class AdminUsersIntegrationTest extends AdminTestSupport {

    @Test
    void listSearchesFiltersAndSorts() throws Exception {
        Session admin = admin();
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Session a = register();
        Session b = register();
        jdbc.update("update users set email = ? where id = ?", "find-" + tag + "-a@example.com", a.userId());
        jdbc.update("update users set email = ?, disabled = true where id = ?", "find-" + tag + "-b@example.com", b.userId());
        entryAt(a.userId(), "2026-01-05T10:00:00Z", "text");
        entryAt(a.userId(), "2026-01-06T10:00:00Z", "text");

        JsonNode all = body(get("/admin/users?q=find-" + tag + "&sort=most_entries", admin));
        assertThat(all.get("total").asInt()).isEqualTo(2);
        assertThat(all.get("pageSize").asInt()).isEqualTo(50);
        assertThat(all.get("items").get(0).get("userId").asString()).isEqualTo(a.userId().toString());
        assertThat(all.get("items").get(0).get("entryCount").asInt()).isEqualTo(2);
        assertThat(all.get("items").get(0).get("signInMethod").asString()).isEqualTo("email");

        get("/admin/users?q=find-" + tag + "&status=disabled", admin)
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].status").value("disabled"));
        get("/admin/users?q=find-" + tag + "&status=active", admin).andExpect(jsonPath("$.total").value(1));
        // "%" and "_" in a search are literal characters, not wildcards.
        get("/admin/users?q=%25", admin).andExpect(jsonPath("$.total").value(0));
        get("/admin/users?status=weird", admin).andExpect(status().isBadRequest());
        get("/admin/users?sort=weird", admin).andExpect(status().isBadRequest());
        get("/admin/users?page=0", admin).andExpect(status().isBadRequest());
        get("/admin/users?signedUpFrom=2020-01-01&signedUpTo=2020-01-31&q=find-" + tag, admin)
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void detailShowsFactsAndNeverAnyFinancialContent() throws Exception {
        Session admin = admin();
        Session me = register();
        entryAt(me.userId(), "2026-12-15T10:00:00Z", "text");
        insertInsight(me.userId());
        jdbc.update("update profiles set goals = 'secret goal', monthly_income = 999999,"
                + " budget_items = '[{\"name\":\"secret item\"}]'::jsonb where user_id = ?", me.userId());

        JsonNode detail = body(get("/admin/users/" + me.userId(), admin));
        assertThat(detail.get("email").asString()).isEqualTo(me.email());
        assertThat(detail.get("entryCount").asInt()).isEqualTo(1);
        assertThat(detail.get("coachQuestions").asInt()).isEqualTo(1);
        assertThat(detail.get("activeDevices").asInt()).isEqualTo(1);
        assertThat(detail.get("entriesPerWeek").size()).isEqualTo(8);
        assertThat(detail.get("hasPhoto").asBoolean()).isFalse();

        // Privacy: only account facts. If a field is ever added, this list must be changed on purpose.
        Set<String> allowed = Set.of("userId", "email", "signedUpAt", "lastActiveAt", "currency", "signInMethod",
                "emailConfirmed", "onboarded", "status", "role", "entryCount", "activeDevices", "lastSignInAt",
                "entriesPerWeek", "coachQuestions", "hasPhoto", "disabledReason", "linkedVisit");
        Set<String> actual = new java.util.HashSet<>();
        detail.propertyNames().forEach(actual::add);
        assertThat(actual).isSubsetOf(allowed);
        for (JsonNode week : detail.get("entriesPerWeek")) {
            Set<String> weekFields = new java.util.HashSet<>();
            week.propertyNames().forEach(weekFields::add);
            assertThat(weekFields).containsExactlyInAnyOrder("weekStart", "entries");
        }
        String raw = detail.toString().toLowerCase();
        for (String forbidden : new String[] {"secret", "999999", "goals", "budget", "amount", "advice", "merchant", "rawtext"}) {
            assertThat(raw).as(forbidden).doesNotContain(forbidden);
        }
        // The list never carries them either.
        String list = body(get("/admin/users?q=" + me.email(), admin)).toString().toLowerCase();
        assertThat(list).doesNotContain("secret").doesNotContain("amount").doesNotContain("goals");
    }

    @Test
    void detailErrors() throws Exception {
        Session admin = admin();
        get("/admin/users/" + UUID.randomUUID(), admin).andExpect(status().isNotFound());
        get("/admin/users/not-a-uuid", admin).andExpect(status().isBadRequest());
    }

    @Test
    void detailShowsTheLinkedVisit() throws Exception {
        Session admin = admin();
        Session me = register();
        eventAt("2026-12-01T10:00:00Z", "visitorlink01", "page_view", null, "landing", "x", null, "mobile", null);
        jdbc.update("insert into visitor_links(user_id, visitor_id) values (?, 'visitorlink01')", me.userId());
        get("/admin/users/" + me.userId(), admin)
                .andExpect(jsonPath("$.linkedVisit.source").value("x"))
                .andExpect(jsonPath("$.linkedVisit.device").value("mobile"));
    }

    @Test
    void disablingBlocksSignInGoogleRefreshAndExistingTokens() throws Exception {
        Session admin = admin();
        Session me = register();

        call(HttpMethod.POST, "/admin/users/" + me.userId() + "/disable", admin, Map.of("reason", "x")).andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/admin/users/" + me.userId() + "/disable", admin, Map.of("reason", "Spamming the coach"))
                .andExpect(status().isOk());

        String disabled = "This account is disabled. Contact support.";
        call(HttpMethod.POST, "/auth/login", (String) null, Map.of("email", me.email(), "password", "password123"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value(disabled));
        call(HttpMethod.POST, "/auth/refresh", (String) null, Map.of("refreshToken", me.refreshToken()))
                .andExpect(status().isUnauthorized()); // tokens were revoked
        get("/profile", me).andExpect(status().isUnauthorized());
        get("/admin/users/" + me.userId(), admin)
                .andExpect(jsonPath("$.status").value("disabled"))
                .andExpect(jsonPath("$.disabledReason").value("Spamming the coach"));

        call(HttpMethod.POST, "/admin/users/" + me.userId() + "/enable", admin).andExpect(status().isOk());
        call(HttpMethod.POST, "/auth/login", (String) null, Map.of("email", me.email(), "password", "password123"))
                .andExpect(status().isOk());

        JsonNode audit = body(get("/admin/audit?adminId=" + admin.userId(), admin));
        assertThat(audit.get("items").get(0).get("action").asString()).isEqualTo("user.enable");
        assertThat(audit.get("items").get(1).get("action").asString()).isEqualTo("user.disable");
        assertThat(audit.get("items").get(1).get("note").asString()).isEqualTo("Spamming the coach");
    }

    @Test
    void aFreshRefreshOnADisabledAccountIsRefused() throws Exception {
        Session admin = admin();
        Session me = register();
        // Disabled directly so the refresh token is still valid: the check itself must refuse it.
        jdbc.update("update users set disabled = true where id = ?", me.userId());
        call(HttpMethod.POST, "/auth/refresh", (String) null, Map.of("refreshToken", me.refreshToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("This account is disabled. Contact support."));
        assertThat(admin).isNotNull();
    }

    @Test
    void anAdminCantDisableOrDeleteThemselves() throws Exception {
        Session admin = admin();
        call(HttpMethod.POST, "/admin/users/" + admin.userId() + "/disable", admin, Map.of("reason", "oops"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("You can't disable your own account."));
        call(HttpMethod.DELETE, "/admin/users/" + admin.userId(), admin, Map.of("confirm", "DELETE"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("You can't delete your own account here."));
        assertThat(count("users", admin.userId())).isEqualTo(1);
    }

    @Test
    void deletingAnAccountRemovesItAndKeepsTheAuditRow() throws Exception {
        Session admin = admin();
        Session me = register();
        entryAt(me.userId(), "2026-12-15T10:00:00Z", "text");

        call(HttpMethod.DELETE, "/admin/users/" + me.userId(), admin, Map.of("confirm", "nope")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Type DELETE to confirm."));
        assertThat(count("users", me.userId())).isEqualTo(1);

        call(HttpMethod.DELETE, "/admin/users/" + me.userId(), admin, Map.of("confirm", "DELETE", "reason", "Asked by email"))
                .andExpect(status().isOk());
        assertThat(count("users", me.userId())).isZero();
        assertThat(count("transactions", me.userId())).isZero();
        call(HttpMethod.DELETE, "/admin/users/" + me.userId(), admin, Map.of("confirm", "DELETE")).andExpect(status().isNotFound());

        JsonNode audit = body(get("/admin/audit?action=user.delete&adminId=" + admin.userId(), admin));
        assertThat(audit.get("items").get(0).get("targetEmail").asString()).isEqualTo(me.email());
        assertThat(audit.get("items").get(0).get("note").asString()).isEqualTo("Asked by email");
    }

    @Test
    void signOutRevokesEverySession() throws Exception {
        Session admin = admin();
        Session me = register();
        call(HttpMethod.POST, "/admin/users/" + me.userId() + "/signout", admin).andExpect(status().isOk());
        call(HttpMethod.POST, "/auth/refresh", (String) null, Map.of("refreshToken", me.refreshToken()))
                .andExpect(status().isUnauthorized());
        get("/admin/users/" + me.userId(), admin).andExpect(jsonPath("$.activeDevices").value(0));
        call(HttpMethod.POST, "/admin/users/" + UUID.randomUUID() + "/signout", admin).andExpect(status().isNotFound());
    }

    @Test
    void resendConfirmation() throws Exception {
        Session admin = admin();
        Session me = register();
        call(HttpMethod.POST, "/admin/users/" + me.userId() + "/resend-confirmation", admin)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("This email is already confirmed."));

        jdbc.update("update users set email_verified = false where id = ?", me.userId());
        call(HttpMethod.POST, "/admin/users/" + me.userId() + "/resend-confirmation", admin).andExpect(status().isOk());
        verify(emailSender, atLeastOnce()).send(eq(me.email()), eq("Confirm your FinLog account"), anyString());
        call(HttpMethod.POST, "/admin/users/" + UUID.randomUUID() + "/resend-confirmation", admin).andExpect(status().isNotFound());
    }
}
