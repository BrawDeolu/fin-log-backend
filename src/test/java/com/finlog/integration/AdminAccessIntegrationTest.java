package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** A1 roles, A2 admin team, A3 audit log. */
class AdminAccessIntegrationTest extends AdminTestSupport {

    private static final String NO_ACCESS = "You don't have access to this.";

    @Test
    void meReturnsTheRoleAndNewUsersAreUsers() throws Exception {
        Session me = register();
        get("/auth/me", me).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("user"));
    }

    @Test
    void emailsInAdminEmailsBecomeAdminsWhenTheySignIn() throws Exception {
        JsonNode body = body(call(HttpMethod.POST, "/auth/register", (String) null,
                Map.of("email", ADMIN_EMAIL, "password", "password123")));
        String token = body.get("token").asString();
        call(HttpMethod.GET, "/auth/me", token, null).andExpect(jsonPath("$.role").value("admin"));
        get("/admin/team", new Session(token, null, null, ADMIN_EMAIL)).andExpect(status().isOk());
    }

    @Test
    void aPlainUserIsRefusedOnEveryAdminRoute() throws Exception {
        Session user = register();
        String[] reads = {"/admin/team", "/admin/audit", "/admin/funnel?from=2026-01-01&to=2026-01-02",
            "/admin/funnel/sources?from=2026-01-01&to=2026-01-02", "/admin/funnel/clicks?from=2026-01-01&to=2026-01-02",
            "/admin/funnel/onboarding?from=2026-01-01&to=2026-01-02", "/admin/overview", "/admin/users",
            "/admin/users/" + UUID.randomUUID(), "/admin/ai?from=2026-01-01&to=2026-01-02", "/admin/status"};
        for (String path : reads) {
            get(path, user).andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value(NO_ACCESS));
        }
        call(HttpMethod.POST, "/admin/team", user, Map.of("email", user.email(), "role", "admin"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value(NO_ACCESS));
    }

    @Test
    void noTokenIsA401() throws Exception {
        call(HttpMethod.GET, "/admin/team", (String) null, null).andExpect(status().isUnauthorized());
    }

    @Test
    void aViewerCanReadButNotChangeAnything() throws Exception {
        Session viewer = viewer();
        UUID someone = register().userId();
        get("/admin/team", viewer).andExpect(status().isOk());
        get("/admin/users/" + someone, viewer).andExpect(status().isOk());

        call(HttpMethod.POST, "/admin/team", viewer, Map.of("email", viewer.email(), "role", "admin")).andExpect(status().isForbidden());
        call(HttpMethod.DELETE, "/admin/team/" + someone, viewer).andExpect(status().isForbidden());
        call(HttpMethod.DELETE, "/admin/users/" + someone, viewer, Map.of("confirm", "DELETE")).andExpect(status().isForbidden());
        call(HttpMethod.POST, "/admin/users/" + someone + "/disable", viewer, Map.of("reason", "because")).andExpect(status().isForbidden());
        call(HttpMethod.POST, "/admin/users/" + someone + "/enable", viewer).andExpect(status().isForbidden());
        call(HttpMethod.POST, "/admin/users/" + someone + "/signout", viewer).andExpect(status().isForbidden());
        call(HttpMethod.POST, "/admin/users/" + someone + "/resend-confirmation", viewer).andExpect(status().isForbidden());
        assertThat(count("users", someone)).isEqualTo(1);
    }

    @Test
    void anAdminAddsAndRemovesTeamMembersAndEachChangeIsAudited() throws Exception {
        Session admin = admin();
        Session other = register();

        call(HttpMethod.POST, "/admin/team", admin, Map.of("email", other.email().toUpperCase(), "role", "viewer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(other.userId().toString()))
                .andExpect(jsonPath("$.role").value("viewer"));
        get("/auth/me", other).andExpect(jsonPath("$.role").value("viewer"));
        JsonNode team = body(get("/admin/team", admin));
        assertThat(team.toString()).contains(other.email()).contains(admin.email());

        call(HttpMethod.DELETE, "/admin/team/" + other.userId(), admin).andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
        get("/auth/me", other).andExpect(jsonPath("$.role").value("user"));

        JsonNode audit = body(get("/admin/audit?adminId=" + admin.userId(), admin));
        assertThat(audit.get("pageSize").asInt()).isEqualTo(50);
        assertThat(audit.get("total").asInt()).isEqualTo(2);
        assertThat(audit.get("items").get(0).get("action").asString()).isEqualTo("team.remove");
        assertThat(audit.get("items").get(1).get("action").asString()).isEqualTo("team.add");
        assertThat(audit.get("items").get(1).get("targetEmail").asString()).isEqualTo(other.email());
        assertThat(audit.get("items").get(1).get("adminEmail").asString()).isEqualTo(admin.email());
    }

    @Test
    void teamErrors() throws Exception {
        Session admin = admin();
        call(HttpMethod.POST, "/admin/team", admin, Map.of("email", "nobody@example.com", "role", "viewer"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("No FinLog account uses that email."));
        call(HttpMethod.POST, "/admin/team", admin, Map.of("email", admin.email(), "role", "owner")).andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/admin/team", admin, Map.of("email", "not-an-email", "role", "viewer")).andExpect(status().isBadRequest());
        call(HttpMethod.DELETE, "/admin/team/" + admin.userId(), admin)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("You can't remove your own access."));
        call(HttpMethod.DELETE, "/admin/team/" + UUID.randomUUID(), admin).andExpect(status().isNotFound());
        call(HttpMethod.DELETE, "/admin/team/" + register().userId(), admin).andExpect(status().isNotFound());
    }

    @Test
    void auditFiltersAndErrors() throws Exception {
        Session admin = admin();
        Session other = register();
        call(HttpMethod.POST, "/admin/team", admin, Map.of("email", other.email(), "role", "viewer")).andExpect(status().isOk());

        get("/admin/audit?action=team.add&adminId=" + admin.userId(), admin).andExpect(jsonPath("$.total").value(1));
        get("/admin/audit?action=user.delete&adminId=" + admin.userId(), admin).andExpect(jsonPath("$.total").value(0));
        get("/admin/audit?from=2020-01-01&to=2020-01-02&adminId=" + admin.userId(), admin).andExpect(jsonPath("$.total").value(0));
        get("/admin/audit?action=nonsense", admin).andExpect(status().isBadRequest());
        get("/admin/audit?page=0", admin).andExpect(status().isBadRequest());
        get("/admin/audit?adminId=nope", admin).andExpect(status().isBadRequest());
    }
}
