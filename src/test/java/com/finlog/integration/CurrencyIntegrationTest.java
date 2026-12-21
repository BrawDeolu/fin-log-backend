package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.finlog.ai.ExtractedTransaction;
import com.finlog.fx.FxService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class CurrencyIntegrationTest extends IntegrationTestBase {

    private static FxService.Rates ngnRates() {
        // 1 NGN = 0.001 USD, so 1 USD = 1000 NGN
        return new FxService.Rates("NGN", java.util.Map.of("USD", new BigDecimal("0.001")), Instant.now());
    }

    private void saveProfile(Session me, String currency) throws Exception {
        call(HttpMethod.PUT, "/profile", me, Map.of(
                        "currency", currency,
                        "monthlyIncome", 1000000,
                        "monthlyBudget", 500000,
                        "savingsTarget", 100000,
                        "budgetItems", List.of(Map.of("label", "Rent", "amount", 200000))))
                .andExpect(status().isOk());
    }

    @Test
    void loggingInAForeignCurrencyKeepsItAndPlanTotalsUseTheHomeValue() throws Exception {
        Session me = register();
        when(fx.rates("NGN")).thenReturn(ngnRates());
        when(ai.extractTransactions(any(), eq("NGN"), any()))
                .thenReturn(List.of(
                        new ExtractedTransaction("expense", new BigDecimal("20"), "Shopping", "Shop", "a hat", "USD"),
                        new ExtractedTransaction("expense", new BigDecimal("500"), "Food & Groceries", null, "beans", null)));

        call(HttpMethod.POST, "/transactions/log", me, Map.of("text", "paid $20 for a hat and 500 for beans", "currency", "NGN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.entries[0].currency").value("USD"))
                .andExpect(jsonPath("$.entries[0].amount").value(20.0))
                .andExpect(jsonPath("$.entries[0].amountHome").value(20000.0))
                .andExpect(jsonPath("$.entries[0].fxRate").value(1000.0))
                .andExpect(jsonPath("$.entries[1].currency").value("NGN"))
                .andExpect(jsonPath("$.entries[1].amountHome").value(500.0))
                .andExpect(jsonPath("$.entries[1].fxRate").value(1.0));

        assertThat(count("transactions", me.userId())).isEqualTo(2);
        call(HttpMethod.GET, "/plan", me).andExpect(jsonPath("$.spent").value(20500.0));
        call(HttpMethod.GET, "/transactions", me).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void foreignEntryIsNotSavedWhenRatesAreDown() throws Exception {
        Session me = register();
        when(fx.rates("NGN")).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        when(ai.extractTransactions(any(), any(), any()))
                .thenReturn(List.of(new ExtractedTransaction("expense", new BigDecimal("20"), "Shopping", null, null, "USD")));

        call(HttpMethod.POST, "/transactions/log", me, Map.of("text", "paid $20", "currency", "NGN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok").value(false));
        assertThat(count("transactions", me.userId())).isZero();
    }

    @Test
    void ratesEndpointReturnsTheCachedRates() throws Exception {
        Session me = register();
        when(fx.rates("NGN")).thenReturn(ngnRates());

        call(HttpMethod.GET, "/rates?base=NGN", me)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.base").value("NGN"))
                .andExpect(jsonPath("$.rates.USD").value(0.001))
                .andExpect(jsonPath("$.asOf").isNotEmpty());
        call(HttpMethod.GET, "/rates?base=NG", me).andExpect(status().isBadRequest());
        call(HttpMethod.GET, "/rates", me).andExpect(status().isBadRequest());
    }

    @Test
    void convertMovesThePlanAndRecalculatesEntries() throws Exception {
        Session me = register();
        saveProfile(me, "NGN");
        UUID naira = insertTransaction(me.userId(), "NGN", "5000", "5000", "1");
        UUID dollars = insertTransaction(me.userId(), "USD", "20", "20000", "1000");
        // 1 USD = 1000 NGN
        when(fx.rates("USD")).thenReturn(new FxService.Rates(
                "USD", java.util.Map.of("NGN", new BigDecimal("1000"), "USD", BigDecimal.ONE), Instant.now()));

        call(HttpMethod.POST, "/profile/currency", me, Map.of("currency", "usd", "mode", "convert"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.currency").value("USD"))
                .andExpect(jsonPath("$.profile.monthlyIncome").value(1000.0))
                .andExpect(jsonPath("$.profile.monthlyBudget").value(500.0))
                .andExpect(jsonPath("$.profile.savingsTarget").value(100.0))
                .andExpect(jsonPath("$.profile.budgetItems[0].amount").value(200.0));

        assertThat(row(naira, "currency")).isEqualTo("NGN");
        assertThat(row(naira, "amount")).isEqualTo("5000.00");
        assertThat(row(naira, "amount_home")).isEqualTo("5.00");
        assertThat(row(dollars, "currency")).isEqualTo("USD");
        assertThat(row(dollars, "amount_home")).isEqualTo("20.00");
        call(HttpMethod.GET, "/plan", me).andExpect(jsonPath("$.currency").value("USD"));
    }

    @Test
    void keepOnlyRelabelsEntriesInTheOldMainCurrency() throws Exception {
        Session me = register();
        saveProfile(me, "NGN");
        UUID naira = insertTransaction(me.userId(), "NGN", "5000", "5000", "1");

        call(HttpMethod.POST, "/profile/currency", me, Map.of("currency", "USD", "mode", "keep"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.currency").value("USD"))
                .andExpect(jsonPath("$.profile.monthlyIncome").value(1000000.0));

        assertThat(row(naira, "currency")).isEqualTo("USD");
        assertThat(row(naira, "amount_home")).isEqualTo("5000.00");
    }

    @Test
    void aFailedSwitchChangesNothing() throws Exception {
        Session me = register();
        saveProfile(me, "NGN");
        UUID naira = insertTransaction(me.userId(), "NGN", "5000", "5000", "1");
        when(fx.rates("USD")).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));

        call(HttpMethod.POST, "/profile/currency", me, Map.of("currency", "USD", "mode", "convert"))
                .andExpect(status().isServiceUnavailable());

        call(HttpMethod.GET, "/profile", me)
                .andExpect(jsonPath("$.currency").value("NGN"))
                .andExpect(jsonPath("$.monthlyIncome").value(1000000.0));
        assertThat(row(naira, "amount_home")).isEqualTo("5000.00");
    }

    /** All or nothing: a failure in the middle of the work (here a value too big for the column) rolls back the plan too. */
    @Test
    void aFailureHalfwayRollsEverythingBack() throws Exception {
        Session me = register();
        saveProfile(me, "NGN");
        UUID small = insertTransaction(me.userId(), "NGN", "5000", "5000", "1");
        insertTransaction(me.userId(), "NGN", "900000000000", "900000000000", "1");
        // 1 NGN = 1000 XXX: the big entry's home value (9e14) no longer fits NUMERIC(14,2)
        when(fx.rates("XXX")).thenReturn(new FxService.Rates(
                "XXX", java.util.Map.of("NGN", new BigDecimal("0.001"), "XXX", BigDecimal.ONE), Instant.now()));

        assertThat(statusOf(call(HttpMethod.POST, "/profile/currency", me, Map.of("currency", "XXX", "mode", "convert"))))
                .isGreaterThanOrEqualTo(500);

        call(HttpMethod.GET, "/profile", me)
                .andExpect(jsonPath("$.currency").value("NGN"))
                .andExpect(jsonPath("$.monthlyIncome").value(1000000.0));
        assertThat(row(small, "amount_home")).isEqualTo("5000.00");
    }

    @Test
    void switchingToTheCurrentCurrencyIsRejected() throws Exception {
        Session me = register();
        call(HttpMethod.POST, "/profile/currency", me, Map.of("currency", "NGN", "mode", "keep"))
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/profile/currency", me, Map.of("currency", "US", "mode", "keep"))
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/profile/currency", me, Map.of("currency", "USD", "mode", "sideways"))
                .andExpect(status().isBadRequest());
    }

    private String row(UUID id, String column) {
        return jdbc.queryForObject("select " + column + "::text from transactions where id = ?", String.class, id);
    }
}
