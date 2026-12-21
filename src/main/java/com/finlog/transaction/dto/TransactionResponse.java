package com.finlog.transaction.dto;

import com.finlog.transaction.Transaction;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TransactionResponse(
        UUID id,
        String kind,
        BigDecimal amount,
        String currency,
        BigDecimal amountHome,
        BigDecimal fxRate,
        String category,
        String merchant,
        String note,
        Instant occurredAt) {

    public static TransactionResponse from(Transaction t) {
        return new TransactionResponse(
                t.getId(),
                t.getKind(),
                t.getAmount(),
                t.getCurrency(),
                t.getAmountHome(),
                t.getFxRate(),
                t.getCategory(),
                t.getMerchant(),
                t.getNote(),
                t.getOccurredAt());
    }
}
