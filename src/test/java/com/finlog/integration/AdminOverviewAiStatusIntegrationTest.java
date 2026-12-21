package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.finlog.ai.ExtractedTransaction;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** O1 overview, G4 via, AI1/AI2 AI stats and category changes, S1 status. */
class AdminOverviewAiStatusIntegrationTest extends AdminTestSupport {

    @Test
    void overviewComparesEachFigureWithTheMatchingEarlierPeriod() throws Exception {
        Session admin = admin();
        // Thursday 2024-05-16; the same weekday-to-date and month-to-date periods before it.
        userCreatedAt("2024-05-16T08:00:00Z", true, true);
        userCreatedAt("2024-05-16T09:00:00Z", false, false);
        Session earlier = userCreatedAt("2024-05-15T09:00:00Z", true, false); // yesterday, this week and month
        userCreatedAt("2024-05-08T09:00:00Z", true, true); // previous week (Mon 05-06 .. Thu 05-09)
        entryAt(earlier.userId(), "2024-05-16T10:00:00Z", "text");
        entryAt(earlier.userId(), "2024-05-16T11:00:00Z", "voice");
        entryAt(earlier.userId(), "2024-05-15T11:00:00Z", "text");

        JsonNode o = body(get("/admin/overview?date=2024-05-16", admin));
        assertThat(o.get("date").asString()).isEqualTo("2024-05-16");
        JsonNode s = o.get("signups");
        assertThat(s.get("today").get("value").asInt()).isEqualTo(2);
        assertThat(s.get("today").get("previous").asInt()).isEqualTo(1);
        assertThat(s.get("confirmedToday").get("value").asInt()).isEqualTo(1);
        assertThat(s.get("week").get("value").asInt()).isEqualTo(3); // Mon 05-13 .. Thu 05-16
        assertThat(s.get("week").get("previous").asInt()).isEqualTo(1); // Mon 05-06 .. Thu 05-09
        assertThat(s.get("month").get("value").asInt()).isEqualTo(4);
        assertThat(o.get("activeUsers").get("daily").get("value").asInt()).isEqualTo(1);
        assertThat(o.get("activeUsers").get("daily").get("previous").asInt()).isEqualTo(1);
        assertThat(o.get("entriesToday").get("total").get("value").asInt()).isEqualTo(2);
        assertThat(o.get("entriesToday").get("total").get("previous").asInt()).isEqualTo(1);
        assertThat(o.get("entriesToday").get("voice").get("value").asInt()).isEqualTo(1);
        // 4 accounts in the 30 days to 05-16 (the 8th, 15th, two on the 16th); 2 are set up.
        assertThat(o.get("setupCompletion30d").get("value").asDouble()).isEqualTo(0.5);

        get("/admin/overview", admin).andExpect(status().isOk()).andExpect(jsonPath("$.date").exists());
        get("/admin/overview?date=nope", admin).andExpect(status().isBadRequest());
    }

    @Test
    void viaIsSavedOnEachEntryAndDefaultsToText() throws Exception {
        Session me = register();
        when(ai.extractTransactions(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyList()))
                .thenReturn(List.of(new ExtractedTransaction("expense", new BigDecimal("500"), "Food & Groceries", "Mama", "beans", "NGN"),
                        new ExtractedTransaction("expense", new BigDecimal("200"), "Transport", "Bolt", "ride", "NGN")));

        call(HttpMethod.POST, "/transactions/log", me, Map.of("text", "beans 500 and bolt 200", "via", "voice")).andExpect(status().isOk());
        call(HttpMethod.POST, "/transactions/log", me, Map.of("text", "beans 500 and bolt 200")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from transactions where user_id = ? and via = 'voice'", Long.class, me.userId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from transactions where user_id = ? and via = 'text'", Long.class, me.userId())).isEqualTo(2);
        call(HttpMethod.POST, "/transactions/log", me, Map.of("text", "beans 500", "via", "carrier-pigeon")).andExpect(status().isBadRequest());
    }

    @Test
    void categoryChangesAreCountedInAccuracy() throws Exception {
        Session admin = admin();
        Session me = register();
        java.util.UUID changed = insertTransaction(me.userId(), "NGN", "10", "10", "1");
        insertTransaction(me.userId(), "NGN", "20", "20", "1");
        jdbc.update("update transactions set created_at = '2023-02-10T10:00:00Z' where user_id = ?", me.userId());

        call(HttpMethod.PATCH, "/transactions/" + changed, me, Map.of("category", "Transport")).andExpect(status().isOk());
        // Picking the category it already has is not a change.
        call(HttpMethod.PATCH, "/transactions/" + changed, me, Map.of("category", "Transport")).andExpect(status().isOk());

        JsonNode ai = body(get("/admin/ai?from=2023-02-01&to=2023-02-28", admin));
        assertThat(ai.get("categoryAccuracy").get("entries").asInt()).isEqualTo(2);
        assertThat(ai.get("categoryAccuracy").get("changed").asInt()).isEqualTo(1);
    }

    @Test
    void aiStatsTotalsSeriesCostErrorsAndTopUsers() throws Exception {
        Session admin = admin();
        Session heavy = register();
        Session light = register();
        // Lagos day 2023-05-10 / 2023-05-11. 2023-05-10T23:30Z is already 05-11 in Lagos.
        aiCall("2023-05-10T10:00:00Z", "log", "test-model", 1000, 200, 0, true, null, 400, heavy.userId());
        aiCall("2023-05-10T11:00:00Z", "log", "test-model", 2000, 400, 0, true, null, 600, heavy.userId());
        aiCall("2023-05-10T23:30:00Z", "log", "test-model", 0, 0, 0, false, "Provider answered 429", 100, light.userId());
        aiCall("2023-05-10T12:00:00Z", "advice", "test-model", 500, 300, 0, true, null, 2000, light.userId());
        aiCall("2023-05-10T12:30:00Z", "transcribe", "test-stt", 0, 0, 30, true, null, 800, heavy.userId());

        JsonNode r = body(get("/admin/ai?from=2023-05-10&to=2023-05-11&bucket=day", admin));
        assertThat(r.get("byFeature").size()).isEqualTo(3);
        JsonNode log = r.get("byFeature").get(0);
        assertThat(log.get("feature").asString()).isEqualTo("log");
        assertThat(log.get("totals").get("calls").asInt()).isEqualTo(3);
        assertThat(log.get("totals").get("failures").asInt()).isEqualTo(1);
        assertThat(log.get("totals").get("avgMs").asInt()).isEqualTo(367); // (400 + 600 + 100) / 3
        assertThat(log.get("totals").get("inputTokens").asInt()).isEqualTo(3000);
        assertThat(log.get("totals").get("outputTokens").asInt()).isEqualTo(600);
        // 3000 in at $3/M + 600 out at $15/M
        assertThat(log.get("totals").get("costUsd").asDouble()).isEqualTo(0.018);
        assertThat(log.get("series").size()).isEqualTo(2);
        assertThat(log.get("series").get(0).get("calls").asInt()).isEqualTo(2);
        assertThat(log.get("series").get(1).get("calls").asInt()).isEqualTo(1); // the 23:30Z call is 05-11 in Lagos
        assertThat(log.get("topErrors").get(0).get("message").asString()).isEqualTo("Provider answered 429");
        assertThat(log.get("topErrors").get(0).get("count").asInt()).isEqualTo(1);

        JsonNode speech = r.get("byFeature").get(2);
        assertThat(speech.get("feature").asString()).isEqualTo("transcribe");
        assertThat(speech.get("totals").get("audioSeconds").asDouble()).isEqualTo(30.0);
        assertThat(speech.get("totals").get("costUsd").asDouble()).isEqualTo(0.003); // 0.5 min at $0.006
        assertThat(r.get("byFeature").get(1).get("totals").get("calls").asInt()).isEqualTo(1);

        JsonNode top = r.get("topUsers");
        assertThat(top.get(0).get("userId").asString()).isEqualTo(heavy.userId().toString());
        assertThat(top.get(0).get("email").asString()).isEqualTo(heavy.email());
        assertThat(top.get(0).get("calls").asInt()).isEqualTo(3);
        assertThat(top.get(1).get("userId").asString()).isEqualTo(light.userId().toString());

        // Quiet period: zeros everywhere, still one row per bucket.
        JsonNode quiet = body(get("/admin/ai?from=2022-01-01&to=2022-01-03", admin));
        assertThat(quiet.get("byFeature").get(0).get("series").size()).isEqualTo(3);
        assertThat(quiet.get("byFeature").get(0).get("totals").get("calls").asInt()).isZero();
        assertThat(quiet.get("topUsers").size()).isZero();

        get("/admin/ai?from=2022-01-01&to=2024-01-01", admin).andExpect(status().isBadRequest());
        get("/admin/ai?from=2022-01-01", admin).andExpect(status().isBadRequest());
    }

    @Test
    void statusAnswers200AndReportsEachPart() throws Exception {
        Session admin = admin();
        JsonNode s = body(get("/admin/status", admin));
        assertThat(s.get("checkedAt").asString()).isNotEmpty();
        assertThat(s.get("api").get("status").asString()).isEqualTo("ok");
        assertThat(s.get("database").get("status").asString()).isIn("ok", "slow");
        assertThat(s.get("database").get("migrationsApplied").asInt()).isGreaterThanOrEqualTo(5);
        assertThat(s.get("database").get("migrationsPending").asInt()).isZero();
        for (String part : new String[] {"email", "rates", "ai", "transcription"}) {
            assertThat(s.get(part).get("status").asString()).as(part).isIn("ok", "slow", "down");
            assertThat(s.get(part).get("note").asString()).as(part).isNotNull();
        }
        assertThat(s.get("transcription").get("configured").asBoolean()).isFalse();
        assertThat(s.get("errors").get("topPaths").isArray()).isTrue();
    }
}
