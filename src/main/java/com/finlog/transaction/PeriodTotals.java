package com.finlog.transaction;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Money in, money out and spending by category between two days, in the main currency. Shared by the MCP summary
 * and the coach's facts so the two never disagree. Same income and expense split as Pulse (PlanService).
 */
@Component
@RequiredArgsConstructor
public class PeriodTotals {

    /** Days, weeks and months follow the user's clock; most FinLog users are in Nigeria (same default as /plan). */
    public static final ZoneId ZONE = ZoneId.of("Africa/Lagos");

    public record CategoryAmount(BigDecimal amount, long count) {
        private CategoryAmount plus(CategoryAmount other) {
            return new CategoryAmount(amount.add(other.amount), count + other.count);
        }
    }

    /** {@code count} covers income and expenses; {@code byCategory} is expenses only. */
    public record Totals(BigDecimal in, BigDecimal out, long count, Map<String, CategoryAmount> byCategory) {

        public BigDecimal spentOn(String category) {
            CategoryAmount spent = byCategory.get(category);
            return spent == null ? BigDecimal.ZERO : spent.amount();
        }
    }

    private final TransactionRepository transactionRepository;

    /** Both days are included. */
    public Totals between(UUID userId, LocalDate from, LocalDate to) {
        List<CategoryTotal> rows = transactionRepository.totalsByCategory(
                userId, from.atStartOfDay(ZONE).toInstant(), to.plusDays(1).atStartOfDay(ZONE).toInstant());
        BigDecimal in = BigDecimal.ZERO;
        BigDecimal out = BigDecimal.ZERO;
        long count = 0;
        Map<String, CategoryAmount> byCategory = new LinkedHashMap<>();
        for (CategoryTotal r : rows) {
            count += r.getCount();
            if ("income".equals(r.getKind())) {
                in = in.add(r.getTotal());
            } else {
                out = out.add(r.getTotal());
                byCategory.merge(
                        r.getCategory(), new CategoryAmount(r.getTotal(), r.getCount()), CategoryAmount::plus);
            }
        }
        return new Totals(in, out, count, byCategory);
    }
}
