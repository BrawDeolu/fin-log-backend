package com.finlog.insight;

import com.finlog.profile.BudgetItem;
import com.finlog.profile.Profile;
import com.finlog.transaction.PeriodTotals;
import com.finlog.transaction.PeriodTotals.Totals;
import com.finlog.transaction.Transaction;
import com.finlog.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/** Works out the coach's {@link CoachFacts}. Everything is rounded once, at the end. */
@Service
@RequiredArgsConstructor
public class CoachFactsService {

    private static final int LARGEST_EXPENSES = 5;
    private static final int TOP_CATEGORIES = 6;
    /** A few days say little about a whole month, so there is no projection before this many. */
    private static final int MIN_DAYS_TO_PROJECT = 5;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final PeriodTotals periodTotals;
    private final TransactionRepository transactionRepository;

    /** {@code profile} may be null. */
    public CoachFacts forUser(UUID userId, Profile profile) {
        return forUser(userId, profile, LocalDate.now(PeriodTotals.ZONE));
    }

    CoachFacts forUser(UUID userId, Profile profile, LocalDate today) {
        YearMonth month = YearMonth.from(today);
        Totals current = periodTotals.between(userId, month.atDay(1), month.atEndOfMonth());
        YearMonth previousMonth = month.minusMonths(1);
        Totals previous = periodTotals.between(userId, previousMonth.atDay(1), previousMonth.atEndOfMonth());

        return new CoachFacts(
                today.toString(),
                profile == null ? "NGN" : profile.getCurrency(),
                plan(profile),
                thisMonth(userId, profile, today, month, current),
                previous.count() == 0 ? null : lastMonth(previousMonth, previous),
                previous.count() == 0 ? null : change(userId, today, previousMonth, current));
    }

    private static CoachFacts.Plan plan(Profile profile) {
        List<BudgetItem> items = profile == null || profile.getBudgetItems() == null ? List.of() : profile.getBudgetItems();
        return new CoachFacts.Plan(
                profile == null || !isSet(profile.getMonthlyIncome()) ? null : money(profile.getMonthlyIncome()),
                items.isEmpty() ? null : items.stream()
                        .map(i -> new BudgetItem(i.label(), i.amount() == null ? null : money(i.amount())))
                        .toList());
    }

    private CoachFacts.ThisMonth thisMonth(
            UUID userId, Profile profile, LocalDate today, YearMonth month, Totals totals) {
        int daysPassed = today.getDayOfMonth();
        int daysLeft = month.lengthOfMonth() - daysPassed;
        BigDecimal projected = canProject(userId, today)
                ? totals.out().multiply(BigDecimal.valueOf(month.lengthOfMonth()))
                        .divide(BigDecimal.valueOf(daysPassed), 2, RoundingMode.HALF_UP)
                : null;
        return new CoachFacts.ThisMonth(
                month.atDay(1).toString(),
                month.atEndOfMonth().toString(),
                daysPassed,
                daysLeft,
                totals.count(),
                money(totals.in()),
                money(totals.out()),
                money(totals.in().subtract(totals.out())),
                totals.out().divide(BigDecimal.valueOf(daysPassed), 2, RoundingMode.HALF_UP),
                projected,
                byCategory(totals),
                largestExpenses(userId, month),
                budget(profile, totals.out(), daysLeft),
                profile == null || !isSet(profile.getSavingsTarget())
                        ? null
                        : new CoachFacts.Savings(money(profile.getSavingsTarget())));
    }

    /** Needs enough days of the month, and enough days since the user's first entry, counting both ends. */
    private boolean canProject(UUID userId, LocalDate today) {
        if (today.getDayOfMonth() < MIN_DAYS_TO_PROJECT) {
            return false;
        }
        Instant first = transactionRepository.firstEntryAt(userId);
        return first != null
                && ChronoUnit.DAYS.between(first.atZone(PeriodTotals.ZONE).toLocalDate(), today) + 1 >= MIN_DAYS_TO_PROJECT;
    }

    private List<CoachFacts.Expense> largestExpenses(UUID userId, YearMonth month) {
        List<Transaction> rows = transactionRepository.largestExpenses(
                userId,
                month.atDay(1).atStartOfDay(PeriodTotals.ZONE).toInstant(),
                month.plusMonths(1).atDay(1).atStartOfDay(PeriodTotals.ZONE).toInstant(),
                PageRequest.of(0, LARGEST_EXPENSES));
        return rows.stream()
                .map(t -> new CoachFacts.Expense(
                        t.getOccurredAt().atZone(PeriodTotals.ZONE).toLocalDate().toString(),
                        money(t.getAmountHome()),
                        t.getCategory(),
                        t.getMerchant(),
                        t.getNote()))
                .toList();
    }

    private static CoachFacts.Budget budget(Profile profile, BigDecimal spent, int daysLeft) {
        if (profile == null || !isSet(profile.getMonthlyBudget())) {
            return null;
        }
        BigDecimal budget = profile.getMonthlyBudget();
        BigDecimal left = budget.subtract(spent);
        return new CoachFacts.Budget(
                money(budget),
                money(spent),
                money(left),
                percent(spent, budget),
                left.signum() > 0 && daysLeft > 0
                        ? left.divide(BigDecimal.valueOf(daysLeft), 2, RoundingMode.HALF_UP)
                        : null);
    }

    private static CoachFacts.LastMonth lastMonth(YearMonth month, Totals totals) {
        return new CoachFacts.LastMonth(
                month.atDay(1).toString(),
                month.atEndOfMonth().toString(),
                totals.count(),
                money(totals.in()),
                money(totals.out()),
                money(totals.in().subtract(totals.out())),
                byCategory(totals));
    }

    private CoachFacts.Change change(UUID userId, LocalDate today, YearMonth previousMonth, Totals current) {
        LocalDate from = previousMonth.atDay(1);
        LocalDate to = previousMonth.atDay(Math.min(today.getDayOfMonth(), previousMonth.lengthOfMonth()));
        Totals before = periodTotals.between(userId, from, to);

        Set<String> top = new TreeSet<>(topCategories(current));
        top.addAll(topCategories(before));
        List<CoachFacts.CategoryChange> categories = top.stream()
                .filter(c -> before.spentOn(c).signum() > 0)
                .map(c -> new CoachFacts.CategoryChange(
                        c, money(current.spentOn(c)), money(before.spentOn(c)),
                        changePercent(current.spentOn(c), before.spentOn(c))))
                .sorted(Comparator.comparing(CoachFacts.CategoryChange::thisMonth).reversed())
                .toList();
        return new CoachFacts.Change(
                from.toString(),
                to.toString(),
                money(current.out()),
                money(before.out()),
                before.out().signum() > 0 ? changePercent(current.out(), before.out()) : null,
                categories);
    }

    private static List<String> topCategories(Totals totals) {
        return byCategory(totals).stream().limit(TOP_CATEGORIES).map(CoachFacts.CategorySpend::category).toList();
    }

    /** Largest first; equal amounts by name so the order never changes between calls. */
    private static List<CoachFacts.CategorySpend> byCategory(Totals totals) {
        return totals.byCategory().entrySet().stream()
                .map(e -> new CoachFacts.CategorySpend(
                        e.getKey(),
                        money(e.getValue().amount()),
                        e.getValue().count(),
                        totals.out().signum() > 0 ? percent(e.getValue().amount(), totals.out()) : 0))
                .sorted(Comparator.comparing(CoachFacts.CategorySpend::amount).reversed()
                        .thenComparing(CoachFacts.CategorySpend::category))
                .toList();
    }

    private static boolean isSet(BigDecimal value) {
        return value != null && value.signum() > 0;
    }

    private static int changePercent(BigDecimal now, BigDecimal before) {
        return percent(now.subtract(before), before);
    }

    private static int percent(BigDecimal part, BigDecimal whole) {
        return part.multiply(HUNDRED).divide(whole, 0, RoundingMode.HALF_UP).intValue();
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
