package com.finlog.transaction;

import com.finlog.ai.AiClient;
import com.finlog.ai.AiClientException;
import com.finlog.ai.ExtractedTransaction;
import com.finlog.transaction.dto.LogEntryRequest;
import com.finlog.transaction.dto.LogEntryResponse;
import com.finlog.transaction.dto.TransactionResponse;
import com.finlog.user.User;
import java.math.BigDecimal;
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

    static final List<String> CATEGORIES = List.of(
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
    private static final int ADVICE_CONTEXT_LIMIT = 200;

    private final TransactionRepository transactionRepository;
    private final AiClient aiClient;

    @Transactional(readOnly = true)
    public List<TransactionResponse> list(User user) {
        return transactionRepository
                .findByUserIdOrderByOccurredAtDesc(user.getId(), PageRequest.of(0, LIST_LIMIT))
                .stream()
                .map(TransactionResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<Transaction> recentForAdvice(User user) {
        return transactionRepository.findByUserIdOrderByOccurredAtDesc(
                user.getId(), PageRequest.of(0, ADVICE_CONTEXT_LIMIT));
    }

    @Transactional
    public LogEntryResponse logEntry(User user, LogEntryRequest request) {
        String currency = (request.currency() == null || request.currency().isBlank())
                ? "NGN"
                : request.currency();

        List<ExtractedTransaction> extracted;
        try {
            extracted = aiClient.extractTransactions(request.text(), currency, CATEGORIES);
        } catch (AiClientException e) {
            return LogEntryResponse.failure(e.getMessage());
        }

        List<Transaction> rows = extracted.stream()
                .map(e -> toTransaction(user, e, request.text(), currency))
                .filter(t -> t.getAmount().compareTo(BigDecimal.ZERO) > 0)
                .toList();

        if (rows.isEmpty()) {
            return LogEntryResponse.failure("I couldn't find an amount in that. Try: \"spent 500 on beans\".");
        }

        transactionRepository.saveAll(rows);
        return LogEntryResponse.success(rows.size());
    }

    @Transactional
    public void delete(User user, UUID id) {
        Transaction transaction = transactionRepository
                .findByIdAndUserId(id, user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found"));
        transactionRepository.delete(transaction);
    }

    private Transaction toTransaction(User user, ExtractedTransaction extracted, String rawText, String currency) {
        Transaction transaction = new Transaction();
        transaction.setUser(user);
        transaction.setKind("income".equals(extracted.kind()) ? "income" : "expense");
        transaction.setAmount(extracted.amount() == null ? BigDecimal.ZERO : extracted.amount().abs());
        transaction.setCurrency(currency);
        transaction.setCategory(
                extracted.category() != null && CATEGORIES.contains(extracted.category())
                        ? extracted.category()
                        : "Other");
        transaction.setMerchant(extracted.merchant());
        transaction.setNote(extracted.note());
        transaction.setRawText(rawText);
        return transaction;
    }
}
