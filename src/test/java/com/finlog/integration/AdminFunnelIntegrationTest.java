package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import tools.jackson.databind.JsonNode;

/**
 * G2 and G3 against a small data set that was counted by hand. Lagos is UTC+1, so 23:30Z is already the next
 * day there. March 2025: Monday the 3rd starts week 1, Monday the 10th starts week 2.
 *
 * <pre>
 * events       v1 page_view 03-03 10:00Z, 03-04 09:00Z      v2 page_view 03-03 23:30Z (= 03-04 Lagos)
 *              v1 click sign_up@hero 03-03                   v2 click pricing@hero 03-03
 *              v3 install + first_open 03-05                 v4 first_open 03-10
 * accounts     u1 03-03 confirmed, set up   u2 03-04 unconfirmed   u3 03-10 confirmed, not set up
 * entries      u1: 03-03 text, 03-03 voice, 03-10 text   u2: 03-04 text
 * </pre>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminFunnelIntegrationTest extends AdminTestSupport {

    Session admin;
    Session u1;
    Session u2;

    @BeforeAll
    void seed() throws Exception {
        admin = admin();
        u1 = userCreatedAt("2025-03-03T08:00:00Z", true, true);
        u2 = userCreatedAt("2025-03-04T09:00:00Z", false, false);
        Session u3 = userCreatedAt("2025-03-10T09:00:00Z", true, false);

        eventAt("2025-03-03T10:00:00Z", "visitorone01", "page_view", null, "landing", "x", null, "mobile", null);
        eventAt("2025-03-04T09:00:00Z", "visitorone01", "page_view", null, "landing", "x", null, "mobile", null);
        eventAt("2025-03-03T23:30:00Z", "visitortwo02", "page_view", null, "landing", null, "news.example", "desktop", null);
        eventAt("2025-03-03T10:05:00Z", "visitorone01", "click", "sign_up@hero", "landing", "x", null, "mobile", null);
        eventAt("2025-03-03T10:06:00Z", "visitortwo02", "click", "pricing@hero", "landing", null, "news.example", "desktop", null);
        eventAt("2025-03-05T10:00:00Z", "visitorthr03", "install", "banner", "app", null, null, "mobile", null);
        eventAt("2025-03-05T10:01:00Z", "visitorthr03", "first_open", null, "app", null, null, "mobile", null);
        eventAt("2025-03-10T10:00:00Z", "visitorfou04", "first_open", null, "app", null, null, "tablet", null);
        // v1 became u1; v2 became u2 (so one signup came from x, one from a referrer).
        jdbc.update("insert into visitor_links(user_id, visitor_id) values (?, 'visitorone01')", u1.userId());
        jdbc.update("insert into visitor_links(user_id, visitor_id) values (?, 'visitortwo02')", u2.userId());
        for (String step : new String[] {"1", "2", "done"}) {
            eventAt("2025-03-03T11:00:00Z", "visitorone01", "onboarding_step", step, "app", null, null, null, u1.userId());
        }
        eventAt("2025-03-04T11:00:00Z", "visitortwo02", "onboarding_step", "1", "app", null, null, null, u2.userId());

        entryAt(u1.userId(), "2025-03-03T09:00:00Z", "text");
        entryAt(u1.userId(), "2025-03-03T09:30:00Z", "voice");
        entryAt(u1.userId(), "2025-03-10T09:00:00Z", "text");
        entryAt(u2.userId(), "2025-03-04T09:00:00Z", "text");
        assertThat(u3).isNotNull();
    }

    private static void assertCounts(JsonNode c, long visits, long appClicks, long downloads, long signups,
            long confirmed, long onboarded, long loggers, long entries, long voice) {
        assertThat(c.get("visits").asLong()).as("visits").isEqualTo(visits);
        assertThat(c.get("appClicks").asLong()).as("appClicks").isEqualTo(appClicks);
        assertThat(c.get("downloads").asLong()).as("downloads").isEqualTo(downloads);
        assertThat(c.get("signups").asLong()).as("signups").isEqualTo(signups);
        assertThat(c.get("confirmed").asLong()).as("confirmed").isEqualTo(confirmed);
        assertThat(c.get("onboarded").asLong()).as("onboarded").isEqualTo(onboarded);
        assertThat(c.get("loggers").asLong()).as("loggers").isEqualTo(loggers);
        assertThat(c.get("entries").asLong()).as("entries").isEqualTo(entries);
        assertThat(c.get("voiceEntries").asLong()).as("voiceEntries").isEqualTo(voice);
    }

    @Test
    void dayBuckets() throws Exception {
        JsonNode f = body(get("/admin/funnel?from=2025-03-03&to=2025-03-16&bucket=day", admin));
        assertCounts(f.get("totals"), 2, 1, 2, 3, 2, 1, 2, 4, 1);
        assertCounts(f.get("previous"), 0, 0, 0, 0, 0, 0, 0, 0, 0);
        assertThat(f.get("series").size()).isEqualTo(14);
        assertThat(f.get("joined").get("visitsThatSignedUp").asInt()).isEqualTo(2);

        JsonNode d3 = f.get("series").get(0); // 03-03
        assertThat(d3.get("date").asString()).isEqualTo("2025-03-03");
        assertCounts(d3, 1, 1, 0, 1, 1, 1, 1, 2, 1);
        JsonNode d4 = f.get("series").get(1); // 03-04: v2's 23:30Z visit lands here in Lagos time
        assertCounts(d4, 2, 0, 0, 1, 0, 0, 1, 1, 0);
        JsonNode d5 = f.get("series").get(2);
        assertCounts(d5, 0, 0, 1, 0, 0, 0, 0, 0, 0);
        assertCounts(f.get("series").get(3), 0, 0, 0, 0, 0, 0, 0, 0, 0); // empty buckets are zeros, not missing
    }

    @Test
    void weekBuckets() throws Exception {
        JsonNode f = body(get("/admin/funnel?from=2025-03-03&to=2025-03-16&bucket=week", admin));
        assertThat(f.get("series").size()).isEqualTo(2);
        assertThat(f.get("series").get(0).get("date").asString()).isEqualTo("2025-03-03");
        assertCounts(f.get("series").get(0), 2, 1, 1, 2, 1, 1, 2, 3, 1);
        assertThat(f.get("series").get(1).get("date").asString()).isEqualTo("2025-03-10");
        assertCounts(f.get("series").get(1), 0, 0, 1, 1, 1, 0, 1, 1, 0);
        assertCounts(f.get("totals"), 2, 1, 2, 3, 2, 1, 2, 4, 1);
    }

    @Test
    void weeksStartOnMondayEvenWhenTheRangeDoesNot() throws Exception {
        JsonNode f = body(get("/admin/funnel?from=2025-03-05&to=2025-03-11&bucket=week", admin));
        assertThat(f.get("series").size()).isEqualTo(2);
        assertThat(f.get("series").get(0).get("date").asString()).isEqualTo("2025-03-03");
        // Counts are clipped to the requested days: only the 5th..9th of the first week.
        assertCounts(f.get("series").get(0), 0, 0, 1, 0, 0, 0, 0, 0, 0);
        assertCounts(f.get("series").get(1), 0, 0, 1, 1, 1, 0, 1, 1, 0);
    }

    @Test
    void monthBucket() throws Exception {
        JsonNode f = body(get("/admin/funnel?from=2025-03-01&to=2025-03-31&bucket=month", admin));
        assertThat(f.get("series").size()).isEqualTo(1);
        assertThat(f.get("series").get(0).get("date").asString()).isEqualTo("2025-03-01");
        assertCounts(f.get("series").get(0), 2, 1, 2, 3, 2, 1, 2, 4, 1);
    }

    @Test
    void previousIsTheSameLengthJustBefore() throws Exception {
        JsonNode f = body(get("/admin/funnel?from=2025-03-10&to=2025-03-16", admin));
        assertCounts(f.get("totals"), 0, 0, 1, 1, 1, 0, 1, 1, 0);
        assertCounts(f.get("previous"), 2, 1, 1, 2, 1, 1, 2, 3, 1); // 03-03 to 03-09
    }

    @Test
    void rangeErrors() throws Exception {
        get("/admin/funnel?from=2025-01-01&to=2026-03-01", admin).andExpect(status().isBadRequest()); // > 400 days
        get("/admin/funnel?from=2025-03-10&to=2025-03-01", admin).andExpect(status().isBadRequest());
        get("/admin/funnel?from=2025-03-01", admin).andExpect(status().isBadRequest());
        get("/admin/funnel?from=nope&to=2025-03-01", admin).andExpect(status().isBadRequest());
        get("/admin/funnel?from=2025-03-01&to=2025-03-02&bucket=year", admin).andExpect(status().isBadRequest());
        get("/admin/funnel?from=2025-03-01&to=2026-04-06&bucket=day", admin).andExpect(status().isBadRequest()); // 401 days
        get("/admin/funnel?from=2025-03-01&to=2026-04-05&bucket=day", admin).andExpect(status().isOk()); // exactly 400 days
    }

    @Test
    void sourcesAndDevices() throws Exception {
        JsonNode s = body(get("/admin/funnel/sources?from=2025-03-03&to=2025-03-16", admin));
        JsonNode bySource = s.get("bySource");
        assertThat(bySource.size()).isEqualTo(2);
        assertThat(bySource.get(0).get("source").asString()).isIn("x", "news.example");
        for (JsonNode row : bySource) {
            assertThat(row.get("visits").asInt()).isEqualTo(1);
            assertThat(row.get("signups").asInt()).isEqualTo(1);
        }
        JsonNode byDevice = s.get("byDevice");
        assertThat(byDevice.size()).isEqualTo(2);
        assertThat(byDevice.toString()).contains("mobile").contains("desktop");
    }

    @Test
    void clicksAreCountedByName() throws Exception {
        JsonNode rows = body(get("/admin/funnel/clicks?from=2025-03-03&to=2025-03-16", admin));
        assertThat(rows.size()).isEqualTo(2);
        for (JsonNode row : rows) {
            assertThat(row.get("clicks").asInt()).isEqualTo(1);
            assertThat(row.get("visitors").asInt()).isEqualTo(1);
        }
        assertThat(rows.toString()).contains("sign_up@hero").contains("pricing@hero");
    }

    @Test
    void onboardingStepsInOrder() throws Exception {
        JsonNode o = body(get("/admin/funnel/onboarding?from=2025-03-03&to=2025-03-09", admin));
        assertThat(o.get("accounts").asInt()).isEqualTo(2);
        JsonNode steps = o.get("steps");
        assertThat(steps.size()).isEqualTo(8);
        assertThat(steps.get(0).get("step").asString()).isEqualTo("1");
        assertThat(steps.get(0).get("reached").asInt()).isEqualTo(2);
        assertThat(steps.get(1).get("reached").asInt()).isEqualTo(1);
        assertThat(steps.get(2).get("reached").asInt()).isZero();
        assertThat(steps.get(7).get("step").asString()).isEqualTo("done");
        assertThat(steps.get(7).get("reached").asInt()).isEqualTo(1);
    }
}
