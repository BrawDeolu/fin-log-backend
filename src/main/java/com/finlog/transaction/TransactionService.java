package com.finlog.transaction;

import com.finlog.ai.AiClient;
import com.finlog.ai.AiClientException;
import com.finlog.ai.ExtractedTransaction;
import com.finlog.fx.FxService;
import com.finlog.profile.Profile;
import com.finlog.profile.ProfileRepository;
import com.finlog.transaction.dto.LogEntryRequest;
import com.finlog.transaction.dto.LogEntryResponse;
import com.finlog.transaction.dto.TransactionResponse;
import com.finlog.user.User;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class TransactionService {

    public static final List<String> CATEGORIES = List.of(
            "Food & Groceries",
            "Transport",
            "Housing & Utilities",
            "Health",
            "Shopping",
            "Entertainment",
            "Education",
            "Family & Gifts",
            "Bills & Subscriptions",
            "Business",
            "Savings & Investment",
            "Income",
            "Transfer",
            "Other");

    private static final int LIST_LIMIT = 300;
    private static final int ADVICE_CONTEXT_LIMIT = 60;

    private final TransactionRepository transactionRepository;
    private final AiClient aiClient;
    private final ProfileRepository profileRepository;
    private final FxService fxService;

    @Transactional(readOnly = true)
    public List<TransactionResponse> list(User user) {
        return transactionRepository
                .findByUserIdOrderByOccurredAtDesc(user.getId(), PageRequest.of(0, LIST_LIMIT))
                .stream()
                .map(TransactionResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public boolean hasEntries(User user) {
        return transactionRepository.existsByUserId(user.getId());
    }

    /** The latest entries between two days, both included. */
    @Transactional(readOnly = true)
    public List<Transaction> recentForAdvice(User user, LocalDate from, LocalDate to) {
        return transactionRepository.findByUserIdAndOccurredAtGreaterThanEqualAndOccurredAtLessThanOrderByOccurredAtDesc(
                user.getId(),
                from.atStartOfDay(PeriodTotals.ZONE).toInstant(),
                to.plusDays(1).atStartOfDay(PeriodTotals.ZONE).toInstant(),
                PageRequest.of(0, ADVICE_CONTEXT_LIMIT));
    }

    public LogEntryResponse logEntry(User user, LogEntryRequest request) {
        return logEntry(user, request, "voice".equals(request.via()) ? "voice" : "text");
    }

    /** {@code via}: how the words arrived: text, voice or assistant (an AI assistant through the MCP connector). */
    @Transactional
    public LogEntryResponse logEntry(User user, LogEntryRequest request, String via) {
        String home = mainCurrency(user, request.currency());

        List<ExtractedTransaction> extracted;
        try {
            extracted = aiClient.extractTransactions(request.text(), home, CATEGORIES);
        } catch (AiClientException e) {
            return LogEntryResponse.failure(e.getMessage());
        }

        List<Transaction> rows = new ArrayList<>();
        for (ExtractedTransaction e : extracted) {
            Transaction t = toTransaction(user, e, request.text(), home, via);
            if (t.getAmount().compareTo(BigDecimal.ZERO) > 0) {
                rows.add(t);
            }
        }

        if (rows.isEmpty()) {
            return LogEntryResponse.failure("I couldn't find an amount in that. Try: \"spent 500 on beans\".");
        }

        FxService.Rates homeRates = rows.stream().anyMatch(t -> !t.getCurrency().equals(home))
                ? fxRatesOrNull(home)
                : null;
        for (Transaction t : rows) {
            BigDecimal rate = BigDecimal.ONE;
            if (!t.getCurrency().equals(home)) {
                rate = homeRates == null ? null : FxService.homeRate(homeRates, t.getCurrency());
                if (rate == null) {
                    // A code the rate provider doesn't know (or no rates at all): don't guess a conversion.
                    if (homeRates == null) {
                        return LogEntryResponse.failure(
                                "I couldn't get today's exchange rate to save that. Try again shortly.");
                    }
                    t.setCurrency(home);
                    rate = BigDecimal.ONE;
                }
            }
            t.setFxRate(rate);
            t.setAmountHome(t.getAmount().multiply(rate).setScale(2, RoundingMode.HALF_UP));
        }

        List<Transaction> saved = transactionRepository.saveAll(rows);
        return LogEntryResponse.success(saved.stream().map(TransactionResponse::from).toList());
    }

    @Transactional
    public TransactionResponse updateCategory(User user, UUID id, String category) {
        if (!CATEGORIES.contains(category)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick one of the listed categories.");
        }
        Transaction transaction = transactionRepository
                .findByIdAndUserId(id, user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found"));
        if (!category.equals(transaction.getCategory())) {
            transaction.setCategory(category);
            transaction.setCategoryChangedAt(java.time.Instant.now());
        }
        return TransactionResponse.from(transaction);
    }

    @Transactional
    public void delete(User user, UUID id) {
        Transaction transaction = transactionRepository
                .findByIdAndUserId(id, user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found"));
        transactionRepository.delete(transaction);
    }

    /** The request's currency, else the one on the profile, else NGN. */
    private String mainCurrency(User user, String requested) {
        if (requested != null && !requested.isBlank()) {
            return requested.trim().toUpperCase();
        }
        return profileRepository
                .findByUserId(user.getId())
                .map(Profile::getCurrency)
                .filter(c -> c != null && !c.isBlank())
                .orElse("NGN");
    }

    private FxService.Rates fxRatesOrNull(String home) {
        try {
            return fxService.rates(home);
        } catch (ResponseStatusException e) {
            return null;
        }
    }

    private Transaction toTransaction(
            User user, ExtractedTransaction extracted, String rawText, String currency, String via) {
        Transaction transaction = new Transaction();
        transaction.setUser(user);
        transaction.setKind("income".equals(extracted.kind()) ? "income" : "expense");
        transaction.setAmount(extracted.amount() == null ? BigDecimal.ZERO : extracted.amount().abs());
        String entryCurrency = extracted.currency() == null ? "" : extracted.currency().trim().toUpperCase();
        transaction.setCurrency(entryCurrency.matches("[A-Z]{3}") ? entryCurrency : currency);
        transaction.setCategory(
                extracted.category() != null && CATEGORIES.contains(extracted.category())
                        ? extracted.category()
                        : "Other");
        transaction.setMerchant(extracted.merchant());
        transaction.setNote(extracted.note());
        transaction.setRawText(rawText);
        transaction.setVia(via);
        return transaction;
    }
}
