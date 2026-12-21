package com.finlog.transaction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.finlog.ai.AiClient;
import com.finlog.ai.ExtractedTransaction;
import com.finlog.fx.FxService;
import com.finlog.profile.ProfileRepository;
import com.finlog.transaction.dto.LogEntryRequest;
import com.finlog.transaction.dto.LogEntryResponse;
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

class TransactionServiceTest {

    private final TransactionRepository repository = mock(TransactionRepository.class);
    private final AiClient ai = mock(AiClient.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final FxService fx = mock(FxService.class);
    private final TransactionService service = new TransactionService(repository, ai, profiles, fx);

    private final User owner = user();
    private final User stranger = user();

    private static User user() {
        User u = new User();
        u.setId(UUID.randomUUID());
        return u;
    }

    @BeforeEach
    void saveAllReturnsRows() {
        when(repository.saveAll(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static ExtractedTransaction entry(String amount, String currency) {
        return new ExtractedTransaction("expense", new BigDecimal(amount), "Shopping", "Shop", "thing", currency);
    }

    @Test
    void foreignEntryKeepsItsCurrencyAndGetsAHomeValue() {
        when(ai.extractTransactions(any(), any(), any())).thenReturn(List.of(entry("20", "USD")));
        // 1 NGN = 0.001 USD  =>  1 USD = 1000 NGN
        when(fx.rates("NGN"))
                .thenReturn(new FxService.Rates("NGN", Map.of("USD", new BigDecimal("0.001")), Instant.now()));

        LogEntryResponse response = service.logEntry(owner, new LogEntryRequest("paid $20 for a hat", "NGN", null));

        assertThat(response.ok()).isTrue();
        assertThat(response.count()).isEqualTo(1);
        var saved = response.entries().get(0);
        assertThat(saved.currency()).isEqualTo("USD");
        assertThat(saved.amount()).isEqualByComparingTo("20");
        assertThat(saved.fxRate()).isEqualByComparingTo("1000");
        assertThat(saved.amountHome()).isEqualByComparingTo("20000");
    }

    @Test
    void entryWithoutACurrencyFallsBackToTheMainOne() {
        when(ai.extractTransactions(any(), any(), any())).thenReturn(List.of(entry("500", null)));

        var saved = service.logEntry(owner, new LogEntryRequest("spent 500 on beans", "NGN", null)).entries().get(0);

        assertThat(saved.currency()).isEqualTo("NGN");
        assertThat(saved.fxRate()).isEqualByComparingTo("1");
        assertThat(saved.amountHome()).isEqualByComparingTo("500");
        verify(fx, never()).rates(any());
    }

    @Test
    void aCurrencyTheProviderDoesNotKnowFallsBackToTheMainOne() {
        when(ai.extractTransactions(any(), any(), any())).thenReturn(List.of(entry("10", "ZZZ")));
        when(fx.rates("NGN")).thenReturn(new FxService.Rates("NGN", Map.of("USD", BigDecimal.ONE), Instant.now()));

        var saved = service.logEntry(owner, new LogEntryRequest("10 zzz", "NGN", null)).entries().get(0);

        assertThat(saved.currency()).isEqualTo("NGN");
        assertThat(saved.amountHome()).isEqualByComparingTo("10");
    }

    @Test
    void noRatesMeansNothingIsSaved() {
        when(ai.extractTransactions(any(), any(), any())).thenReturn(List.of(entry("20", "USD")));
        when(fx.rates("NGN")).thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));

        LogEntryResponse response = service.logEntry(owner, new LogEntryRequest("paid $20", "NGN", null));

        assertThat(response.ok()).isFalse();
        verify(repository, never()).saveAll(any());
    }

    @Test
    void ownerCanChangeTheCategory() {
        Transaction t = new Transaction();
        t.setId(UUID.randomUUID());
        t.setAmount(BigDecimal.TEN);
        t.setAmountHome(BigDecimal.TEN);
        when(repository.findByIdAndUserId(t.getId(), owner.getId())).thenReturn(Optional.of(t));

        var updated = service.updateCategory(owner, t.getId(), "Transport");

        assertThat(updated.category()).isEqualTo("Transport");
        assertThat(t.getCategory()).isEqualTo("Transport");
    }

    @Test
    void unknownCategoryIsRejected() {
        assertThatThrownBy(() -> service.updateCategory(owner, UUID.randomUUID(), "Snacks"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
    }

    @Test
    void anotherUsersEntryIsNotFound() {
        UUID id = UUID.randomUUID();
        when(repository.findByIdAndUserId(id, stranger.getId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateCategory(stranger, id, "Transport"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
    }
}
