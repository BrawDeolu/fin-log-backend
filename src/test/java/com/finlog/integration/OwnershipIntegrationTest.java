package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** Users can only ever read or change their own data. */
class OwnershipIntegrationTest extends IntegrationTestBase {

    @Test
    void anotherUserCannotChangeOrDeleteMyEntries() throws Exception {
        Session me = register();
        Session other = register();
        UUID tx = insertTransaction(me.userId(), "NGN", "2000", "2000", "1");

        call(HttpMethod.PATCH, "/transactions/" + tx, other, Map.of("category", "Health"))
                .andExpect(status().isNotFound());
        call(HttpMethod.DELETE, "/transactions/" + tx, other).andExpect(status().isNotFound());

        assertThat(jdbc.queryForObject("select category from transactions where id = ?", String.class, tx))
                .isEqualTo("Other");

        call(HttpMethod.PATCH, "/transactions/" + tx, me, Map.of("category", "Transport"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("Transport"));
    }

    @Test
    void anotherUserCannotDeleteMyInsight() throws Exception {
        Session me = register();
        Session other = register();
        UUID insight = insertInsight(me.userId());

        call(HttpMethod.DELETE, "/insights/" + insight, other).andExpect(status().isNotFound());
        assertThat(count("insights", me.userId())).isEqualTo(1);

        call(HttpMethod.DELETE, "/insights/" + insight, me)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));
        assertThat(count("insights", me.userId())).isZero();
    }

    @Test
    void listsAndPlanOnlyShowMyOwnData() throws Exception {
        Session me = register();
        Session other = register();
        insertTransaction(me.userId(), "NGN", "5000", "5000", "1");
        insertTransaction(other.userId(), "NGN", "900000", "900000", "1");

        call(HttpMethod.GET, "/transactions", me)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].amount").value(5000.0));
        call(HttpMethod.GET, "/plan", me).andExpect(jsonPath("$.spent").value(5000.0));
    }

    @Test
    void deletingMyAccountLeavesEveryoneElseUntouched() throws Exception {
        Session me = register();
        Session other = register();
        insertTransaction(other.userId(), "NGN", "10", "10", "1");
        insertInsight(other.userId());

        call(HttpMethod.DELETE, "/account", me, Map.of("password", "password123")).andExpect(status().isOk());

        assertThat(count("users", other.userId())).isEqualTo(1);
        assertThat(count("profiles", other.userId())).isEqualTo(1);
        assertThat(count("transactions", other.userId())).isEqualTo(1);
        assertThat(count("insights", other.userId())).isEqualTo(1);
        call(HttpMethod.GET, "/profile", other).andExpect(status().isOk());
    }

    @Test
    void everyProtectedEndpointNeedsASignedInUser() throws Exception {
        UUID id = UUID.randomUUID();
        String[][] routes = {
            {"GET", "/transactions"}, {"PATCH", "/transactions/" + id}, {"DELETE", "/transactions/" + id},
            {"GET", "/insights"}, {"DELETE", "/insights/" + id}, {"GET", "/plan"}, {"GET", "/profile"},
            {"POST", "/profile/currency"}, {"POST", "/profile/avatar"}, {"DELETE", "/profile/avatar"},
            {"GET", "/settings/notifications"}, {"PUT", "/settings/notifications"}, {"GET", "/rates?base=NGN"},
            {"POST", "/transcribe"}, {"POST", "/auth/password"}, {"DELETE", "/account"}, {"GET", "/auth/me"},
        };
        for (String[] route : routes) {
            assertThat(statusOf(call(HttpMethod.valueOf(route[0]), route[1], (String) null, null)))
                    .as(route[0] + " " + route[1])
                    .isEqualTo(401);
        }
    }
}
