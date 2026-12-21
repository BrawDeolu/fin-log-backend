package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.finlog.tracking.DataRetentionJob;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

/** G1 POST /events. */
class AdminEventsIntegrationTest extends AdminTestSupport {

    @Autowired DataRetentionJob retention;

    private static String visitor() {
        return "v" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private static Object event(String type, String name) {
        return Map.of("type", type, "name", name, "path", "/", "at", "2026-12-21T14:30:02.120Z");
    }

    private Object batch(String visitor, Object... events) {
        return Map.of("visitorId", visitor, "source", "landing",
                "context", Map.of("referrer", "x.com", "utmSource", "x", "utmMedium", null, "utmCampaign", "launch",
                        "device", "mobile", "standalone", false),
                "events", List.of(events));
    }

    @Test
    void savesOneRowPerEventWithoutAToken() throws Exception {
        String v = visitor();
        call(HttpMethod.POST, "/events", (String) null, batch(v, event("page_view", null), event("click", "sign_up@hero")))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.ok").value(true));

        assertThat(jdbc.queryForObject("select count(*) from events where visitor_id = ?", Long.class, v)).isEqualTo(2);
        var row = jdbc.queryForMap("select * from events where visitor_id = ? and type = 'click'", v);
        assertThat(row).containsEntry("name", "sign_up@hero").containsEntry("utm_source", "x")
                .containsEntry("device", "mobile").containsEntry("standalone", false).containsEntry("user_id", null);
        // Nothing that identifies the device is stored.
        assertThat(row.keySet()).doesNotContain("ip", "ip_address", "user_agent");
    }

    @Test
    void aBadOrExpiredTokenIsNeverA401() throws Exception {
        call(HttpMethod.POST, "/events", "not-a-token", batch(visitor(), event("page_view", null))).andExpect(status().isAccepted());
    }

    @Test
    void aSignedInSignupLinksTheVisitorToTheUserOnce() throws Exception {
        Session me = register();
        String first = visitor();
        String second = visitor();
        call(HttpMethod.POST, "/events", me, batch(first, event("signup", "email"))).andExpect(status().isAccepted());
        call(HttpMethod.POST, "/events", me, batch(second, event("signup", "email"))).andExpect(status().isAccepted());

        assertThat(jdbc.queryForObject("select visitor_id from visitor_links where user_id = ?", String.class, me.userId()))
                .isEqualTo(first);
        assertThat(jdbc.queryForObject("select user_id from events where visitor_id = ?", UUID.class, first)).isEqualTo(me.userId());

        // Anonymous signup events link nothing.
        call(HttpMethod.POST, "/events", (String) null, batch(visitor(), event("signup", "email"))).andExpect(status().isAccepted());
    }

    @Test
    void invalidBodiesAre400() throws Exception {
        call(HttpMethod.POST, "/events", (String) null, Map.of("visitorId", "short", "source", "landing", "events", List.of(event("page_view", null))))
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/events", (String) null, Map.of("visitorId", visitor(), "source", "tv", "events", List.of(event("page_view", null))))
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/events", (String) null, batch(visitor())).andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/events", (String) null, batch(visitor(), event("nonsense", null))).andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/events", (String) null, Map.of("visitorId", visitor(), "source", "app")).andExpect(status().isBadRequest());
        // `at` must be a date-time string: a number is not an epoch time, and nothing in the batch is saved.
        String v = visitor();
        call(HttpMethod.POST, "/events", (String) null, batch(v, event("page_view", null), Map.of("type", "page_view", "path", "/", "at", 0)))
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/events", (String) null, batch(v, Map.of("type", "page_view", "path", "/", "at", "yesterday")))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select count(*) from events where visitor_id = ?", Long.class, v)).isZero();
    }

    @Test
    void eventsBeyondFiftyAreDropped() throws Exception {
        String v = visitor();
        List<Object> events = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            events.add(event("page_view", null));
        }
        call(HttpMethod.POST, "/events", (String) null, batch(v, events.toArray())).andExpect(status().isAccepted());
        assertThat(jdbc.queryForObject("select count(*) from events where visitor_id = ?", Long.class, v)).isEqualTo(50);
    }

    @Test
    void anAddressIsLimitedTo120EventsAMinute() throws Exception {
        String address = "203.0.113." + (int) (Math.random() * 200 + 1);
        for (int i = 0; i < 2; i++) {
            send(address, 50, 202);
        }
        send(address, 20, 202); // 120 so far
        send(address, 1, 429);
        // Another address is unaffected.
        send("198.51.100." + (int) (Math.random() * 200 + 1), 1, 202);
    }

    private void send(String address, int n, int expected) throws Exception {
        List<Object> events = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            events.add(event("page_view", null));
        }
        mvc.perform(post("/events").header("X-Real-IP", address).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(batch(visitor(), events.toArray()))))
                .andExpect(status().is(expected));
    }

    @Test
    void eventsOlderThanThirteenMonthsAreDeleted() throws Exception {
        String v = visitor();
        eventAt("2020-01-01T00:00:00Z", v, "page_view", null, "landing", null, null, "desktop", null);
        call(HttpMethod.POST, "/events", (String) null, batch(v, event("page_view", null))).andExpect(status().isAccepted());
        retention.purgeEvents();
        assertThat(jdbc.queryForObject("select count(*) from events where visitor_id = ?", Long.class, v)).isEqualTo(1);
    }
}
