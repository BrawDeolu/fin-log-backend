package com.finlog.ai;

import java.math.BigDecimal;

public record ExtractedTransaction(String kind, BigDecimal amount, String category, String merchant, String note, String currency) {
}
