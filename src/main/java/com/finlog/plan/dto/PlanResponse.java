package com.finlog.plan.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * The user's plan (from their profile) compared with what actually happened in one calendar month.
 * Money fields are in the profile currency; percents are whole numbers.
 */
public record PlanResponse(
        String month,
        String timeZone,
        String currency,
        int daysInMonth,
        /** Days of the month that have started, including today (all of them for a past month). */
        int daysElapsed,
        /** Days left including today (0 for a past month). */
        int daysLeft,
        BigDecimal monthlyIncome,
        BigDecimal monthlyBudget,
        BigDecimal savingsTarget,
        BigDecimal income,
        BigDecimal spent,
        BigDecimal net,
        BigDecimal lastMonthSpent,
        /** Change in spending against the whole of last month; null when last month had none. */
        Integer spentChangePercent,
        /** Null when income this month is zero. */
        Integer savingsRatePercent,
        /** Null when no monthly budget is set. */
        Budget budget,
        /** Null when no savings target is set. */
        Savings savings,
        List<BudgetLine> budgetLines,
        /** Spending in categories that no budget line covers; null when there are no budget lines. */
        BigDecimal unplannedSpent,
        List<CategorySpend> categories) {

    public enum PaceStatus {
        ON_TRACK,
        AHEAD_OF_PACE,
        OVER_BUDGET
    }

    public enum LineStatus {
        UNDER,
        NEAR_LIMIT,
        OVER,
        /** The label didn't match any spending category, so spending can't be tracked against it. */
        NO_MATCH
    }

    public record Budget(
            BigDecimal remaining,
            int usedPercent,
            /** Budget spread evenly over the month, up to and including today. */
            BigDecimal expectedByNow,
            /** Month-end spend if the current daily rate continues. */
            BigDecimal projectedSpent,
            /** What can be spent per remaining day (including today) to stay within budget. */
            BigDecimal safeDailySpend,
            PaceStatus status) {
    }

    public record Savings(BigDecimal target, BigDecimal kept, int progressPercent) {
    }

    public record BudgetLine(
            String label,
            BigDecimal planned,
            BigDecimal spent,
            BigDecimal remaining,
            Integer usedPercent,
            LineStatus status,
            List<String> categories) {
    }

    public record CategorySpend(String category, BigDecimal spent, long count, BigDecimal lastMonthSpent) {
    }
}
