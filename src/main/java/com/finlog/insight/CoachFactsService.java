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
    public CoachFacts forUser(UUID userId, Profile profile, CoachPeriod picked, LocalDate today) {
        boolean currentMonth = picked.isCurrentMonth(today);
        CoachPeriod period = picked;
        if (picked.isAllTime()) {
            LocalDate first = firstDay(userId);
            period = new CoachPeriod(picked.label(), first == null || first.isAfter(today) ? today : first, today);
        } else if (currentMonth) {
            period = new CoachPeriod(picked.label(), picked.from(), today);
        }
        // The running month is counted to its end, like Pulse does.
        LocalDate end = currentMonth ? today.withDayOfMonth(today.lengthOfMonth()) : period.to();
        Totals current = periodTotals.between(userId, period.from(), end);

        CoachPeriod compared = picked.isAllTime() ? null : period.before();
        CoachPeriod previous = currentMonth
                ? new CoachPeriod(null, period.from().minusMonths(1), period.from().minusDays(1))
                : compared;
        Totals before = previous == null ? null : periodTotals.between(userId, previous.from(), previous.to());
        boolean comparable = before != null && before.count() > 0;

        return new CoachFacts(
                today.toString(),
                profile == null ? "NGN" : profile.getCurrency(),
                new CoachFacts.Period(period.label(), period.from().toString(), period.to().toString()),
                plan(profile),
                picked(userId, profile, today, period, end, currentMonth, picked.isOneMonth(), current),
                comparable ? lastMonth(previous, before) : null,
                comparable ? change(userId, compared, current) : null);
    }

    private static CoachFacts.Plan plan(Profile profile) {
        List<BudgetItem> items = profile == null || profile.getBudgetItems() == null ? List.of() : profile.getBudgetItems();
        return new CoachFacts.Plan(
                profile == null || !isSet(profile.getMonthlyIncome()) ? null : money(profile.getMonthlyIncome()),
                items.isEmpty() ? null : items.stream()
                        .map(i -> new BudgetItem(i.label(), i.amount() == null ? null : money(i.amount())))
                        .toList());
    }

    /** A monthly budget says nothing about three months of spending, so it is only sent with a single month. */
    private CoachFacts.ThisMonth picked(
            UUID userId, Profile profile, LocalDate today, CoachPeriod period, LocalDate end, boolean currentMonth,
            boolean oneMonth, Totals totals) {
        int daysPassed = (int) ChronoUnit.DAYS.between(period.from(), period.to()) + 1;
        int daysLeft = (int) ChronoUnit.DAYS.between(period.to(), end);
        BigDecimal projected = currentMonth && canProject(userId, today)
                ? totals.out().multiply(BigDecimal.valueOf(today.lengthOfMonth()))
                        .divide(BigDecimal.valueOf(daysPassed), 2, RoundingMode.HALF_UP)
                : null;
        return new CoachFacts.ThisMonth(
                period.from().toString(),
                end.toString(),
                daysPassed,
                daysLeft,
                totals.count(),
                money(totals.in()),
                money(totals.out()),
                money(totals.in().subtract(totals.out())),
                totals.out().divide(BigDecimal.valueOf(daysPassed), 2, RoundingMode.HALF_UP),
                projected,
                byCategory(totals),
                largestExpenses(userId, period.from(), end),
                oneMonth ? budget(profile, totals.out(), daysLeft) : null,
                !oneMonth || profile == null || !isSet(profile.getSavingsTarget())
                        ? null
                        : new CoachFacts.Savings(money(profile.getSavingsTarget())));
    }

    /** Needs enough days of the month, and enough days since the user's first entry, counting both ends. */
    private boolean canProject(UUID userId, LocalDate today) {
        if (today.getDayOfMonth() < MIN_DAYS_TO_PROJECT) {
            return false;
        }
        LocalDate first = firstDay(userId);
        return first != null && ChronoUnit.DAYS.between(first, today) + 1 >= MIN_DAYS_TO_PROJECT;
    }

    private LocalDate firstDay(UUID userId) {
        Instant first = transactionRepository.firstEntryAt(userId);
        return first == null ? null : first.atZone(PeriodTotals.ZONE).toLocalDate();
    }

    private List<CoachFacts.Expense> largestExpenses(UUID userId, LocalDate from, LocalDate to) {
        List<Transaction> rows = transactionRepository.largestExpenses(
                userId,
                from.atStartOfDay(PeriodTotals.ZONE).toInstant(),
                to.plusDays(1).atStartOfDay(PeriodTotals.ZONE).toInstant(),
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

    private static CoachFacts.LastMonth lastMonth(CoachPeriod period, Totals totals) {
        return new CoachFacts.LastMonth(
                period.from().toString(),
                period.to().toString(),
                totals.count(),
                money(totals.in()),
                money(totals.out()),
                money(totals.in().subtract(totals.out())),
                byCategory(totals));
    }

    private CoachFacts.Change change(UUID userId, CoachPeriod compared, Totals current) {
        Totals before = periodTotals.between(userId, compared.from(), compared.to());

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
                compared.from().toString(),
                compared.to().toString(),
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
