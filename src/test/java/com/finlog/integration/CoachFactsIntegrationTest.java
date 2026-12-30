package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.finlog.mcp.McpTools;
import com.finlog.transaction.PeriodTotals;
import com.finlog.user.UserRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** What the coach is sent, checked against the numbers the rest of the app shows. */
class CoachFactsIntegrationTest extends IntegrationTestBase {

    private static final String FACTS = "Facts (computed by FinLog, already correct):\n";
    private static final String PROFILE = "\n\nProfile:\n";
    private static final String ENTRIES = "\n\nRecent entries (latest ";

    @Autowired private McpTools mcpTools;
    @Autowired private UserRepository users;

    private void entry(UUID user, String kind, String category, String amount, String currency, String home, Instant at) {
        jdbc.update("insert into transactions(id,user_id,kind,amount,currency,category,raw_text,amount_home,fx_rate,occurred_at)"
                        + " values (?,?,?,?::numeric,?,?,'seed',?::numeric,1,?)",
                UUID.randomUUID(), user, kind, amount, currency, category, home, Timestamp.from(at));
    }

    private static Instant firstOfThisMonth() {
        return LocalDate.now(PeriodTotals.ZONE).withDayOfMonth(1).atStartOfDay(PeriodTotals.ZONE).toInstant();
    }

    /** Asks the coach and returns the prompt it was sent. */
    private String promptFor(Session me, String question) throws Exception {
        when(ai.getAdvice(any(), any())).thenReturn("Headline: Doing fine\n\nKeep going.");
        JsonNode response = body(call(HttpMethod.POST, "/insights/advice", me, Map.of("question", question))
                .andExpect(status().isOk()));
        assertThat(response.get("ok").asBoolean()).isTrue();
        assertThat(response.get("advice").asString()).isEqualTo("Keep going.");
        assertThat(response.at("/insight/headline").asString()).isEqualTo("Doing fine");
        ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(ai, atLeastOnce()).getAdvice(system.capture(), prompt.capture());
        assertThat(system.getValue()).contains("Every number you mention must come from Facts.");
        return prompt.getValue();
    }

    private JsonNode facts(String prompt) {
        assertThat(prompt).startsWith(FACTS);
        return json.readTree(prompt.substring(FACTS.length(), prompt.indexOf(PROFILE)));
    }

    @Test
    void factsMatchThePlanAndTheSummaryWithMixedCurrencies() throws Exception {
        Session me = register();
        call(HttpMethod.PUT, "/profile", me, Map.of("currency", "NGN", "monthlyBudget", 30000, "savingsTarget", 5000))
                .andExpect(status().isOk());
        Instant now = firstOfThisMonth();
        entry(me.userId(), "income", "Income", "100000", "NGN", "100000", now);
        entry(me.userId(), "expense", "Shopping", "20", "USD", "20000", now);
        entry(me.userId(), "expense", "Food & Groceries", "500.55", "NGN", "500.55", now);
        entry(me.userId(), "expense", "Food & Groceries", "700", "NGN", "700", now);
        entry(me.userId(), "expense", "Transport", "900", "NGN", "900", now.minusSeconds(1));

        JsonNode facts = facts(promptFor(me, "How much of my budget have I used?"));
        JsonNode month = facts.get("thisMonth");
        JsonNode plan = body(call(HttpMethod.GET, "/plan", me));
        JsonNode summary = json.valueToTree(
                mcpTools.call("get_summary", null, users.findById(me.userId()).orElseThrow()).data());

        assertThat(month.get("moneyOut").decimalValue()).isEqualByComparingTo("21200.55");
        assertThat(month.get("moneyOut").decimalValue()).isEqualByComparingTo(plan.get("spent").decimalValue());
        assertThat(month.get("moneyOut").decimalValue()).isEqualByComparingTo(summary.get("moneyOut").decimalValue());
        assertThat(month.get("moneyIn").decimalValue()).isEqualByComparingTo(summary.get("moneyIn").decimalValue());
        assertThat(month.get("entryCount").asInt()).isEqualTo(4).isEqualTo(summary.get("entryCount").asInt());
        assertThat(month.at("/budget/usedPercent").asInt()).isEqualTo(71)
                .isEqualTo(plan.at("/budget/usedPercent").asInt())
                .isEqualTo(summary.at("/budget/usedPercent").asInt());

        assertThat(month.get("byCategory")).hasSameSizeAs(plan.get("categories"));
        for (int i = 0; i < month.get("byCategory").size(); i++) {
            JsonNode row = month.get("byCategory").get(i);
            assertThat(row.get("category").asString()).isEqualTo(plan.get("categories").get(i).get("category").asString());
            assertThat(row.get("amount").decimalValue())
                    .isEqualByComparingTo(plan.get("categories").get(i).get("spent").decimalValue());
            assertThat(row.get("amount").decimalValue())
                    .isEqualByComparingTo(summary.get("byCategory").get(i).get("amount").decimalValue());
        }
        assertThat(month.get("largestExpenses")).hasSize(3);
        assertThat(month.at("/largestExpenses/0/amount").decimalValue()).isEqualByComparingTo("20000");
        assertThat(facts.at("/lastMonth/moneyOut").decimalValue()).isEqualByComparingTo("900");
    }

    @Test
    void sendsFactsThenProfileThenTheLatestSixtyEntriesThenTheQuestion() throws Exception {
        Session me = register();
        Instant start = Instant.now().minusSeconds(3600);
        for (int i = 0; i < 65; i++) {
            entry(me.userId(), "expense", "Other", String.valueOf(1000 + i), "NGN", String.valueOf(1000 + i), start.plusSeconds(i));
        }

        String prompt = promptFor(me, "Where does it all go?");
        assertThat(prompt).containsSubsequence(FACTS, PROFILE, ENTRIES).endsWith("]\n\nWhere does it all go?");
        String entries = prompt.substring(prompt.indexOf(":\n", prompt.indexOf(ENTRIES)) + 2, prompt.lastIndexOf("\n\n"));
        JsonNode sent = json.readTree(entries);
        assertThat(sent).hasSize(60);
        assertThat(sent.get(0).get("amount").asInt()).isEqualTo(1064);
        assertThat(sent.get(59).get("amount").asInt()).isEqualTo(1005);
        assertThat(prompt).doesNotContain("password");

        assertThat(promptFor(me, "")).endsWith("\n\nGive me an overview and 3 things to improve.");
    }

    @Test
    void newUserWithoutABudgetGetsNoBudgetAndNoComparison() throws Exception {
        Session me = register();
        entry(me.userId(), "expense", "Transport", "100", "NGN", "100", Instant.now());

        JsonNode facts = facts(promptFor(me, "How am I doing?"));
        assertThat(facts.at("/thisMonth/budget").isNull()).isTrue();
        assertThat(facts.get("lastMonth").isNull()).isTrue();
        assertThat(facts.get("changeVsLastMonth").isNull()).isTrue();
        assertThat(facts.get("thisMonth").has("projectedMoneyOut")).isFalse();
    }

    @Test
    void aPickedPeriodLimitsTheEntriesAndTheTagIsSavedButNotSentToTheModel() throws Exception {
        Session me = register();
        LocalDate first = LocalDate.now(PeriodTotals.ZONE).withDayOfMonth(1);
        entry(me.userId(), "expense", "Transport", "100", "NGN", "100", firstOfThisMonth());
        entry(me.userId(), "expense", "Transport", "777", "NGN", "777", firstOfThisMonth().minusSeconds(1));

        String tag = "[Period: Last month (" + first.minusMonths(1) + " to " + first.minusDays(1) + "). Today is "
                + LocalDate.now(PeriodTotals.ZONE) + ". Use only entries dated in this period.] ";
        String question = "q".repeat(500);
        String prompt = promptFor(me, tag + question);

        assertThat(facts(prompt).at("/thisMonth/moneyOut").decimalValue()).isEqualByComparingTo("777");
        assertThat(facts(prompt).at("/period/label").asString()).isEqualTo("Last month");
        assertThat(prompt).contains("Recent entries (latest 1,").endsWith("]\n\n" + question).doesNotContain("[Period:");
        assertThat(body(call(HttpMethod.GET, "/insights", me)).at("/0/question").asString()).isEqualTo(tag + question);
        assertThat(promptFor(me, tag)).endsWith("\n\nGive me an overview and 3 things to improve.");
    }
}
