package com.finlog.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.finlog.fx.FxService;
import com.finlog.profile.dto.SwitchCurrencyRequest;
import com.finlog.profile.dto.SwitchCurrencyRequest.Mode;
import com.finlog.transaction.Transaction;
import com.finlog.transaction.TransactionRepository;
import com.finlog.user.User;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ProfileCurrencyServiceTest {

    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final TransactionRepository transactions = mock(TransactionRepository.class);
    private final FxService fx = mock(FxService.class);
    private final ProfileService profileService = new ProfileService(profiles, mock(AvatarStorage.class));
    private final ProfileCurrencyService service =
            new ProfileCurrencyService(profiles, transactions, fx, profileService);

    private final User user = new User();
    private Profile profile;
    private Transaction naira;
    private Transaction dollars;

    @BeforeEach
    void setUp() {
        user.setId(UUID.randomUUID());
        profile = new Profile();
        profile.setCurrency("NGN");
        profile.setMonthlyIncome(new BigDecimal("1000000"));
        profile.setMonthlyBudget(new BigDecimal("500000"));
        profile.setBudgetItems(List.of(new BudgetItem("Rent", new BigDecimal("200000"))));
        when(profiles.findByUserId(user.getId())).thenReturn(Optional.of(profile));

        naira = tx("5000", "NGN", "1", "5000");
        dollars = tx("20", "USD", "1000", "20000");
        when(transactions.findByUserId(user.getId())).thenReturn(List.of(naira, dollars));
    }

    private static Transaction tx(String amount, String currency, String rate, String home) {
        Transaction t = new Transaction();
        t.setAmount(new BigDecimal(amount));
        t.setCurrency(currency);
        t.setFxRate(new BigDecimal(rate));
        t.setAmountHome(new BigDecimal(home));
        return t;
    }

    @Test
    void convertMovesThePlanAndRecalculatesEntryHomeValues() {
        // 1 USD = 1000 NGN
        when(fx.rates("USD")).thenReturn(new FxService.Rates(
                "USD", Map.of("NGN", new BigDecimal("1000"), "USD", BigDecimal.ONE), Instant.now()));

        var response = service.switchCurrency(user, new SwitchCurrencyRequest("usd", Mode.convert));

        assertThat(response.currency()).isEqualTo("USD");
        assertThat(response.monthlyIncome()).isEqualByComparingTo("1000");
        assertThat(response.monthlyBudget()).isEqualByComparingTo("500");
        assertThat(response.budgetItems().get(0).amount()).isEqualByComparingTo("200");
        // entries keep amount and currency, home value moves
        assertThat(naira.getCurrency()).isEqualTo("NGN");
        assertThat(naira.getAmount()).isEqualByComparingTo("5000");
        assertThat(naira.getAmountHome()).isEqualByComparingTo("5");
        assertThat(dollars.getCurrency()).isEqualTo("USD");
        assertThat(dollars.getFxRate()).isEqualByComparingTo("1");
        assertThat(dollars.getAmountHome()).isEqualByComparingTo("20");
    }

    @Test
    void keepOnlyRelabelsEntriesInTheOldMainCurrency() {
        var response = service.switchCurrency(user, new SwitchCurrencyRequest("USD", Mode.keep));

        assertThat(response.currency()).isEqualTo("USD");
        assertThat(response.monthlyIncome()).isEqualByComparingTo("1000000");
        assertThat(naira.getCurrency()).isEqualTo("USD");
        assertThat(naira.getAmountHome()).isEqualByComparingTo("5000");
        assertThat(dollars.getCurrency()).isEqualTo("USD");
        assertThat(dollars.getAmountHome()).isEqualByComparingTo("20");
    }

    @Test
    void failureLeavesNothingChanged() {
        when(fx.rates("USD")).thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> service.switchCurrency(user, new SwitchCurrencyRequest("USD", Mode.convert)))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(profile.getCurrency()).isEqualTo("NGN");
        assertThat(profile.getMonthlyIncome()).isEqualByComparingTo("1000000");
    }

    @Test
    void switchingToTheCurrentCurrencyIsRejected() {
        assertThatThrownBy(() -> service.switchCurrency(user, new SwitchCurrencyRequest("ngn", Mode.keep)))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
    }
}
