package com.finlog.insight;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.finlog.profile.BudgetItem;
import java.math.BigDecimal;
import java.util.List;

/**
 * The figures the coach may quote, worked out by FinLog so the model never has to add anything up. Sent as JSON.
 * Amounts are in the main currency, percentages are whole numbers and dates are {@code YYYY-MM-DD}. Parts that
 * don't apply are sent as null; fields marked NON_NULL are left out instead.
 */
public record CoachFacts(
        String today,
        String currency,
        Plan plan,
        ThisMonth thisMonth,
        LastMonth lastMonth,
        Change changeVsLastMonth) {

    /** What the user planned, as saved on their profile. */
    public record Plan(BigDecimal monthlyIncome, List<BudgetItem> budgetItems) {
    }

    public record ThisMonth(
            String from,
            String to,
            int daysPassed,
            int daysLeft,
            long entryCount,
            BigDecimal moneyIn,
            BigDecimal moneyOut,
            BigDecimal net,
            BigDecimal averageDailySpend,
            @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal projectedMoneyOut,
            List<CategorySpend> byCategory,
            List<Expense> largestExpenses,
            Budget budget,
            Savings savings) {
    }

    /** The whole of last month. */
    public record LastMonth(
            String from,
            String to,
            long entryCount,
            BigDecimal moneyIn,
            BigDecimal moneyOut,
            BigDecimal net,
            List<CategorySpend> byCategory) {
    }

    public record CategorySpend(String category, BigDecimal amount, long count, int shareOfSpendPercent) {
    }

    public record Expense(String date, BigDecimal amount, String category, String merchant, String note) {
    }

    public record Budget(
            BigDecimal spendBudget, BigDecimal spent, BigDecimal left, int usedPercent, BigDecimal perDayLeft) {
    }

    public record Savings(BigDecimal savingsBudget) {
    }

    /**
     * This month so far against the same days of last month, {@code lastMonthFrom} to {@code lastMonthTo}, so a
     * part-finished month isn't compared with a whole one.
     */
    public record Change(
            String lastMonthFrom,
            String lastMonthTo,
            BigDecimal moneyOutThisMonth,
            BigDecimal moneyOutLastMonthSameDays,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer moneyOutPercent,
            List<CategoryChange> byCategory) {
    }

    public record CategoryChange(
            String category, BigDecimal thisMonth, BigDecimal lastMonthSameDays, int changePercent) {
    }
}
