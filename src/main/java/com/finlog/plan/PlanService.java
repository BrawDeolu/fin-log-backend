package com.finlog.plan;

import com.finlog.plan.dto.PlanResponse;
import com.finlog.plan.dto.PlanResponse.BudgetLine;
import com.finlog.plan.dto.PlanResponse.CategorySpend;
import com.finlog.plan.dto.PlanResponse.LineStatus;
import com.finlog.plan.dto.PlanResponse.PaceStatus;
import com.finlog.profile.BudgetItem;
import com.finlog.profile.Profile;
import com.finlog.profile.ProfileRepository;
import com.finlog.transaction.CategoryTotal;
import com.finlog.transaction.TransactionRepository;
import com.finlog.user.User;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Budget vs actual for one month. Mirrors the calculations the original app's Pulse tab and
 * reflection did in the browser (pace threshold, budget-line matching), so clients get the same numbers.
 */
@Service
@RequiredArgsConstructor
public class PlanService {

    /** Spending more than 15% above the even-spread budget for today counts as ahead of pace. */
    private static final BigDecimal PACE_TOLERANCE = new BigDecimal("1.15");
    private static final int NEAR_LIMIT_PERCENT = 80;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /**
     * Common budget-line words that don't share a word with the category they belong to
     * (e.g. "Rent" -> Housing & Utilities). Matched against each word of the label.
     */
    private static final Map<String, String> KEYWORD_CATEGORIES = keywordCategories();

    private final ProfileRepository profileRepository;
    private final TransactionRepository transactionRepository;

    @Transactional(readOnly = true)
    public PlanResponse getPlan(User user, YearMonth month, ZoneId zone) {
        LocalDate today = LocalDate.now(zone);
        if (month.isAfter(YearMonth.from(today))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "month can't be in the future");
        }
        Profile profile = profileRepository
                .findByUserId(user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile not found"));

        Totals current = totals(user, month, zone);
        Totals previous = totals(user, month.minusMonths(1), zone);

        int daysInMonth = month.lengthOfMonth();
        boolean isCurrentMonth = month.equals(YearMonth.from(today));
        int daysElapsed = isCurrentMonth ? today.getDayOfMonth() : daysInMonth;
        int daysLeft = daysInMonth - daysElapsed + (isCurrentMonth ? 1 : 0);

        BigDecimal spent = current.spent();
        BigDecimal net = current.income().subtract(spent);

        List<BudgetLine> lines = new ArrayList<>();
        Set<String> plannedCategories = new HashSet<>();
        for (BudgetItem item : profile.getBudgetItems()) {
            List<String> categories = matchCategories(item.label(), current.expenseByCategory().keySet());
            plannedCategories.addAll(categories);
            lines.add(budgetLine(item, categories, current));
        }
        BigDecimal unplannedSpent = null;
        if (!lines.isEmpty()) {
            unplannedSpent = current.expenseByCategory().entrySet().stream()
                    .filter(e -> !plannedCategories.contains(e.getKey()))
                    .map(e -> e.getValue().total())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        List<CategorySpend> categories = current.expenseByCategory().entrySet().stream()
                .map(e -> new CategorySpend(
                        e.getKey(),
                        money(e.getValue().total()),
                        e.getValue().count(),
                        money(previous.expenseOf(e.getKey()))))
                .sorted(Comparator.comparing(CategorySpend::spent).reversed())
                .toList();

        return new PlanResponse(
                month.toString(),
                zone.getId(),
                profile.getCurrency(),
                daysInMonth,
                daysElapsed,
                daysLeft,
                profile.getMonthlyIncome(),
                profile.getMonthlyBudget(),
                profile.getSavingsTarget(),
                money(current.income()),
                money(spent),
                money(net),
                money(previous.spent()),
                previous.spent().signum() > 0 ? percent(spent.subtract(previous.spent()), previous.spent()) : null,
                current.income().signum() > 0 ? percent(net, current.income()) : null,
                budget(profile.getMonthlyBudget(), spent, daysInMonth, daysElapsed, daysLeft),
                savings(profile.getSavingsTarget(), net),
                lines,
                unplannedSpent == null ? null : money(unplannedSpent),
                categories);
    }

    private Totals totals(User user, YearMonth month, ZoneId zone) {
        List<CategoryTotal> rows = transactionRepository.totalsByCategory(
                user.getId(),
                month.atDay(1).atStartOfDay(zone).toInstant(),
                month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant());
        BigDecimal income = BigDecimal.ZERO;
        Map<String, CategoryAmount> expenses = new LinkedHashMap<>();
        for (CategoryTotal row : rows) {
            if ("income".equals(row.getKind())) {
                income = income.add(row.getTotal());
            } else {
                expenses.merge(
                        row.getCategory(),
                        new CategoryAmount(row.getTotal(), row.getCount()),
                        (a, b) -> new CategoryAmount(a.total().add(b.total()), a.count() + b.count()));
            }
        }
        return new Totals(income, expenses);
    }

    private static PlanResponse.Budget budget(
            BigDecimal monthlyBudget, BigDecimal spent, int daysInMonth, int daysElapsed, int daysLeft) {
        if (monthlyBudget == null || monthlyBudget.signum() <= 0) {
            return null;
        }
        BigDecimal remaining = monthlyBudget.subtract(spent);
        BigDecimal expectedByNow = monthlyBudget
                .multiply(BigDecimal.valueOf(daysElapsed))
                .divide(BigDecimal.valueOf(daysInMonth), 2, RoundingMode.HALF_UP);
        BigDecimal projected = spent
                .multiply(BigDecimal.valueOf(daysInMonth))
                .divide(BigDecimal.valueOf(daysElapsed), 2, RoundingMode.HALF_UP);
        BigDecimal safeDaily = remaining.signum() > 0 && daysLeft > 0
                ? remaining.divide(BigDecimal.valueOf(daysLeft), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        PaceStatus status;
        if (spent.compareTo(monthlyBudget) > 0) {
            status = PaceStatus.OVER_BUDGET;
        } else if (spent.compareTo(expectedByNow.multiply(PACE_TOLERANCE)) > 0) {
            status = PaceStatus.AHEAD_OF_PACE;
        } else {
            status = PaceStatus.ON_TRACK;
        }
        return new PlanResponse.Budget(
                money(remaining),
                percent(spent, monthlyBudget),
                money(expectedByNow),
                money(projected),
                money(safeDaily),
                status);
    }

    private static PlanResponse.Savings savings(BigDecimal target, BigDecimal net) {
        if (target == null || target.signum() <= 0) {
            return null;
        }
        BigDecimal kept = net.max(BigDecimal.ZERO);
        return new PlanResponse.Savings(money(target), money(kept), percent(kept, target));
    }

    private static BudgetLine budgetLine(BudgetItem item, List<String> categories, Totals current) {
        BigDecimal planned = item.amount() == null ? BigDecimal.ZERO : item.amount();
        if (categories.isEmpty()) {
            return new BudgetLine(item.label(), money(planned), null, null, null, LineStatus.NO_MATCH, List.of());
        }
        BigDecimal spent = categories.stream().map(current::expenseOf).reduce(BigDecimal.ZERO, BigDecimal::add);
        Integer usedPercent = planned.signum() > 0 ? percent(spent, planned) : null;
        LineStatus status;
        if (spent.compareTo(planned) > 0) {
            status = LineStatus.OVER;
        } else if (usedPercent != null && usedPercent >= NEAR_LIMIT_PERCENT) {
            status = LineStatus.NEAR_LIMIT;
        } else {
            status = LineStatus.UNDER;
        }
        return new BudgetLine(
                item.label(), money(planned), money(spent), money(planned.subtract(spent)), usedPercent, status, categories);
    }

    /**
     * Categories (with spending this month) that a budget line label refers to. Uses the original
     * app's rule (exact, containment, or the label containing the category's first word), plus
     * {@link #KEYWORD_CATEGORIES} for labels like "Rent" or "Data".
     */
    static List<String> matchCategories(String label, Set<String> categories) {
        String key = label == null ? "" : label.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) {
            return List.of();
        }
        Set<String> keywordHits = new HashSet<>();
        for (String word : key.split("[^a-z]+")) {
            String category = KEYWORD_CATEGORIES.get(word);
            if (category != null) {
                keywordHits.add(category);
            }
        }
        List<String> matches = new ArrayList<>();
        for (String category : categories) {
            String c = category.toLowerCase(Locale.ROOT);
            String firstWord = c.split(" ")[0];
            if (c.equals(key) || c.contains(key) || key.contains(firstWord) || keywordHits.contains(category)) {
                matches.add(category);
            }
        }
        return matches;
    }

    private static Map<String, String> keywordCategories() {
        Map<String, String> map = new HashMap<>();
        put(map, "Housing & Utilities", "rent", "house", "electricity", "light", "nepa", "power", "water", "gas", "utility", "utilities");
        put(map, "Bills & Subscriptions", "data", "airtime", "internet", "wifi", "subscription", "subscriptions", "netflix", "dstv", "gotv", "phone", "bill", "bills");
        put(map, "Food & Groceries", "groceries", "grocery", "eating", "lunch", "breakfast", "dinner", "chop");
        put(map, "Transport", "fuel", "petrol", "uber", "bolt", "bus", "car", "transport");
        put(map, "Health", "hospital", "drugs", "medicine", "pharmacy", "gym");
        put(map, "Education", "school", "fees", "tuition", "books", "course", "courses");
        put(map, "Family & Gifts", "gift", "gifts", "parents", "mum", "dad", "family");
        put(map, "Savings & Investment", "savings", "save", "invest", "investment", "investments");
        put(map, "Entertainment", "fun", "outing", "outings", "movies", "cinema", "party");
        put(map, "Shopping", "clothes", "clothing", "shoes");
        return Map.copyOf(map);
    }

    private static void put(Map<String, String> map, String category, String... words) {
        for (String word : words) {
            map.put(word, category);
        }
    }

    private static int percent(BigDecimal part, BigDecimal whole) {
        return part.multiply(HUNDRED).divide(whole, 0, RoundingMode.HALF_UP).intValue();
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private record CategoryAmount(BigDecimal total, long count) {
    }

    private record Totals(BigDecimal income, Map<String, CategoryAmount> expenseByCategory) {

        BigDecimal spent() {
            return expenseByCategory.values().stream()
                    .map(CategoryAmount::total)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        BigDecimal expenseOf(String category) {
            CategoryAmount amount = expenseByCategory.get(category);
            return amount == null ? BigDecimal.ZERO : amount.total();
        }
    }
}
