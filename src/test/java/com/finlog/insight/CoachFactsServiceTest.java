package com.finlog.insight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.finlog.profile.BudgetItem;
import com.finlog.profile.Profile;
import com.finlog.transaction.CategoryTotal;
import com.finlog.transaction.PeriodTotals;
import com.finlog.transaction.Transaction;
import com.finlog.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class CoachFactsServiceTest {

    private static final UUID USER = UUID.randomUUID();

    private final List<Transaction> entries = new ArrayList<>();
    private final TransactionRepository repository = mock(TransactionRepository.class);
    private final CoachFactsService service = new CoachFactsService(new PeriodTotals(repository), repository);

    private record Row(String kind, String category, BigDecimal total, long count) implements CategoryTotal {
        @Override public String getKind() {
            return kind;
        }

        @Override public String getCategory() {
            return category;
        }

        @Override public BigDecimal getTotal() {
            return total;
        }

        @Override public long getCount() {
            return count;
        }
    }

    /** Stands in for the queries, over {@link #entries}. The real ones run in CoachFactsIntegrationTest. */
    @BeforeEach
    void queries() {
        when(repository.totalsByCategory(eq(USER), any(), any())).thenAnswer(call -> between(
                        call.getArgument(1), call.getArgument(2)).stream()
                .map(t -> new Row(t.getKind(), t.getCategory(), t.getAmountHome(), 1))
                .toList());
        when(repository.largestExpenses(eq(USER), any(), any(), any())).thenAnswer(call -> between(
                        call.getArgument(1), call.getArgument(2)).stream()
                .filter(t -> !"income".equals(t.getKind()))
                .sorted(Comparator.comparing(Transaction::getAmountHome).reversed())
                .limit(call.<Pageable>getArgument(3).getPageSize())
                .toList());
        when(repository.firstEntryAt(USER)).thenAnswer(call ->
                entries.stream().map(Transaction::getOccurredAt).min(Comparator.naturalOrder()).orElse(null));
    }

    private List<Transaction> between(Instant from, Instant to) {
        return entries.stream()
                .filter(t -> !t.getOccurredAt().isBefore(from) && t.getOccurredAt().isBefore(to))
                .toList();
    }

    private void entry(String kind, String day, String category, String amount) {
        Transaction t = new Transaction();
        t.setKind(kind);
        t.setCategory(category);
        t.setAmount(new BigDecimal(amount));
        t.setAmountHome(new BigDecimal(amount));
        t.setOccurredAt(LocalDate.parse(day).atTime(12, 0).atZone(PeriodTotals.ZONE).toInstant());
        entries.add(t);
    }

    private void spend(String day, String category, String amount) {
        entry("expense", day, category, amount);
    }

    private static Profile profile(String budget, String savings) {
        Profile p = new Profile();
        p.setMonthlyBudget(budget == null ? null : new BigDecimal(budget));
        p.setSavingsTarget(savings == null ? null : new BigDecimal(savings));
        return p;
    }

    private CoachFacts on(String today, Profile profile) {
        return ask(today, profile, "How am I doing?");
    }

    private CoachFacts ask(String today, Profile profile, String question) {
        LocalDate day = LocalDate.parse(today);
        return service.forUser(USER, profile, CoachPeriod.read(question, day).period(), day);
    }

    private CoachFacts on(String today) {
        return on(today, profile(null, null));
    }

    @Test
    void worksOutTheContractsExample() {
        entry("income", "2026-12-01", "Income", "450000");
        spend("2026-12-02", "Food & Groceries", "92000");
        spend("2026-12-20", "Transport", "61500");
        spend("2026-12-21", "Other", "158900");

        CoachFacts facts = on("2026-12-29", profile("300000", "50000"));
        CoachFacts.ThisMonth m = facts.thisMonth();
        assertThat(facts.today()).isEqualTo("2026-12-29");
        assertThat(facts.currency()).isEqualTo("NGN");
        assertThat(m.from()).isEqualTo("2026-12-01");
        assertThat(m.to()).isEqualTo("2026-12-31");
        assertThat(m.daysPassed()).isEqualTo(29);
        assertThat(m.daysLeft()).isEqualTo(2);
        assertThat(m.entryCount()).isEqualTo(4);
        assertThat(m.moneyIn()).isEqualTo("450000.00");
        assertThat(m.moneyOut()).isEqualTo("312400.00");
        assertThat(m.net()).isEqualTo("137600.00");
        assertThat(m.averageDailySpend()).isEqualTo("10772.41");
        assertThat(m.projectedMoneyOut()).isEqualTo("333944.83");
        assertThat(m.byCategory()).extracting(CoachFacts.CategorySpend::category)
                .containsExactly("Other", "Food & Groceries", "Transport");
        assertThat(m.byCategory()).extracting(CoachFacts.CategorySpend::shareOfSpendPercent).containsExactly(51, 29, 20);
        assertThat(m.budget()).isEqualTo(new CoachFacts.Budget(
                new BigDecimal("300000.00"), new BigDecimal("312400.00"), new BigDecimal("-12400.00"), 104, null));
        assertThat(m.savings().savingsBudget()).isEqualTo("50000.00");
    }

    @Test
    void projectsFromTheFifthDayOfTheMonth() {
        spend("2026-10-01", "Transport", "100");
        spend("2026-12-02", "Transport", "100");

        assertThat(on("2026-12-04").thisMonth().projectedMoneyOut()).isNull();
        assertThat(on("2026-12-05").thisMonth().projectedMoneyOut()).isEqualTo("620.00");
    }

    @Test
    void someoneWhoJoinedMidMonthGetsAProjectionAfterFiveDaysOfEntries() {
        spend("2026-12-20", "Transport", "240");

        assertThat(on("2026-12-23").thisMonth().projectedMoneyOut()).isNull();
        assertThat(on("2026-12-24").thisMonth().projectedMoneyOut()).isEqualTo("310.00");
    }

    @Test
    void sharesWhatIsLeftOverTheDaysAfterToday() {
        spend("2026-12-01", "Transport", "100");

        assertThat(on("2026-12-21", profile("1100", null)).thisMonth().budget().perDayLeft()).isEqualTo("100.00");
        CoachFacts.ThisMonth lastDay = on("2026-12-31", profile("1100", null)).thisMonth();
        assertThat(lastDay.daysLeft()).isZero();
        assertThat(lastDay.budget().perDayLeft()).isNull();
        assertThat(lastDay.budget().left()).isEqualTo("1000.00");
    }

    @Test
    void januaryLooksBackToDecember() {
        spend("2026-12-03", "Transport", "100");
        spend("2027-01-02", "Transport", "150");

        CoachFacts facts = on("2027-01-10");
        assertThat(facts.lastMonth().from()).isEqualTo("2026-12-01");
        assertThat(facts.lastMonth().to()).isEqualTo("2026-12-31");
        assertThat(facts.changeVsLastMonth().moneyOutPercent()).isEqualTo(50);
    }

    @Test
    void comparesWithTheSameDaysOfLastMonth() {
        spend("2026-11-10", "Food & Groceries", "80");
        spend("2026-11-11", "Food & Groceries", "1000");
        spend("2026-12-10", "Food & Groceries", "92");

        CoachFacts facts = on("2026-12-10");
        assertThat(facts.lastMonth().moneyOut()).isEqualTo("1080.00");
        CoachFacts.Change change = facts.changeVsLastMonth();
        assertThat(change.lastMonthFrom()).isEqualTo("2026-11-01");
        assertThat(change.lastMonthTo()).isEqualTo("2026-11-10");
        assertThat(change.moneyOutPercent()).isEqualTo(15);
        assertThat(change.byCategory()).containsExactly(new CoachFacts.CategoryChange(
                "Food & Groceries", new BigDecimal("92.00"), new BigDecimal("80.00"), 15));
    }

    @Test
    void the31stStopsAtTheEndOfAShorterMonth() {
        spend("2026-11-30", "Transport", "100");
        spend("2026-12-31", "Transport", "50");

        CoachFacts.Change change = on("2026-12-31").changeVsLastMonth();
        assertThat(change.lastMonthTo()).isEqualTo("2026-11-30");
        assertThat(change.moneyOutPercent()).isEqualTo(-50);
    }

    @Test
    void firstMonthHasNothingToCompareWith() {
        spend("2026-12-02", "Transport", "100");

        CoachFacts facts = on("2026-12-10");
        assertThat(facts.lastMonth()).isNull();
        assertThat(facts.changeVsLastMonth()).isNull();
    }

    @Test
    void incomeOnlyLastMonthGivesNoPercentages() {
        entry("income", "2026-11-02", "Income", "500");
        spend("2026-12-02", "Transport", "100");

        CoachFacts facts = on("2026-12-10");
        assertThat(facts.lastMonth().moneyIn()).isEqualTo("500.00");
        assertThat(facts.lastMonth().byCategory()).isEmpty();
        assertThat(facts.changeVsLastMonth().moneyOutPercent()).isNull();
        assertThat(facts.changeVsLastMonth().byCategory()).isEmpty();
    }

    @Test
    void comparesOnlyCategoriesInEitherMonthsTopSix() {
        for (int i = 1; i <= 8; i++) {
            spend("2026-11-01", "C" + i, String.valueOf(i * 10));
            spend("2026-12-01", "C" + i, String.valueOf(i * 10));
        }
        spend("2026-12-01", "New", "500");

        assertThat(on("2026-12-10").changeVsLastMonth().byCategory())
                .extracting(CoachFacts.CategoryChange::category)
                .containsExactly("C8", "C7", "C6", "C5", "C4", "C3");
    }

    @Test
    void listsTheFiveLargestExpensesAndNeverIncome() {
        entry("income", "2026-12-01", "Income", "9999");
        for (int i = 1; i <= 7; i++) {
            spend("2026-12-0" + i, "Transport", String.valueOf(i));
        }

        List<CoachFacts.Expense> largest = on("2026-12-10").thisMonth().largestExpenses();
        assertThat(largest).extracting(CoachFacts.Expense::amount).extracting(BigDecimal::intValue)
                .containsExactly(7, 6, 5, 4, 3);
        assertThat(largest.getFirst().date()).isEqualTo("2026-12-07");
    }

    @Test
    void monthsFollowLagosTime() {
        spend("2026-12-01", "Transport", "100");
        // 23:30 UTC on 30 November is already 1 December in Lagos.
        entries.getFirst().setOccurredAt(Instant.parse("2026-11-30T23:30:00Z"));

        CoachFacts facts = on("2026-12-10");
        assertThat(facts.lastMonth()).isNull();
        assertThat(facts.thisMonth().largestExpenses().getFirst().date()).isEqualTo("2026-12-01");
    }

    @Test
    void noProfileAndNoEntriesThisMonthStillWorks() {
        CoachFacts facts = on("2026-12-10", null);
        assertThat(facts.currency()).isEqualTo("NGN");
        assertThat(facts.plan().monthlyIncome()).isNull();
        assertThat(facts.plan().budgetItems()).isNull();
        assertThat(facts.thisMonth().moneyOut()).isEqualTo("0.00");
        assertThat(facts.thisMonth().budget()).isNull();
        assertThat(facts.thisMonth().savings()).isNull();
    }

    @Test
    void jsonSendsNullForPartsThatDontApplyAndLeavesTheProjectionOut() {
        spend("2026-12-02", "Transport", "100");
        Profile profile = profile("0", null);
        profile.setMonthlyIncome(new BigDecimal("450000"));
        profile.setBudgetItems(List.of(new BudgetItem("Rent", new BigDecimal("1500.5"))));

        String text = new ObjectMapper().writeValueAsString(on("2026-12-03", profile));
        JsonNode facts = new ObjectMapper().readTree(text);
        assertThat(facts.get("lastMonth").isNull()).isTrue();
        assertThat(facts.get("changeVsLastMonth").isNull()).isTrue();
        assertThat(facts.at("/thisMonth/budget").isNull()).isTrue();
        assertThat(facts.at("/thisMonth/savings").isNull()).isTrue();
        assertThat(facts.get("thisMonth").has("projectedMoneyOut")).isFalse();
        assertThat(text).contains("\"monthlyIncome\":450000.00", "{\"label\":\"Rent\",\"amount\":1500.50}");
    }

    @Test
    void lastMonthIsComparedWithTheWholeMonthBefore() {
        spend("2026-10-31", "Transport", "100");
        spend("2026-11-30", "Transport", "150");
        spend("2026-12-01", "Transport", "999");

        CoachFacts facts = ask("2026-12-29", profile("300", "50"),
                "[Period: Last month (2026-11-01 to 2026-11-30). Today is 2026-12-29.] Hi");
        assertThat(facts.period()).isEqualTo(new CoachFacts.Period("Last month", "2026-11-01", "2026-11-30"));
        assertThat(facts.thisMonth().moneyOut()).isEqualTo("150.00");
        assertThat(facts.thisMonth().daysPassed()).isEqualTo(30);
        assertThat(facts.thisMonth().daysLeft()).isZero();
        assertThat(facts.thisMonth().averageDailySpend()).isEqualTo("5.00");
        assertThat(facts.thisMonth().projectedMoneyOut()).isNull();
        assertThat(facts.thisMonth().budget().usedPercent()).isEqualTo(50);
        assertThat(facts.thisMonth().largestExpenses()).hasSize(1);
        assertThat(facts.lastMonth().from()).isEqualTo("2026-10-01");
        assertThat(facts.lastMonth().to()).isEqualTo("2026-10-31");
        assertThat(facts.changeVsLastMonth().moneyOutPercent()).isEqualTo(50);
    }

    @Test
    void threeMonthsHaveNoMonthlyBudgetAndCompareWithTheThreeBefore() {
        spend("2026-07-01", "Transport", "100");
        spend("2026-09-30", "Transport", "500");
        spend("2026-10-01", "Transport", "200");

        CoachFacts facts = ask("2026-12-29", profile("300", "50"),
                "[Period: Last 3 months (2026-10-01 to 2026-12-29). Today is 2026-12-29.] Hi");
        assertThat(facts.thisMonth().moneyOut()).isEqualTo("200.00");
        assertThat(facts.thisMonth().budget()).isNull();
        assertThat(facts.thisMonth().savings()).isNull();
        assertThat(facts.thisMonth().projectedMoneyOut()).isNull();
        assertThat(facts.lastMonth().from()).isEqualTo("2026-07-01");
        assertThat(facts.lastMonth().to()).isEqualTo("2026-09-29");
        assertThat(facts.changeVsLastMonth().moneyOutPercent()).isEqualTo(100);
    }

    @Test
    void allTimeCoversEverythingAndComparesWithNothing() {
        spend("2024-02-10", "Transport", "100");
        spend("2026-12-02", "Transport", "50");

        CoachFacts facts = ask("2026-12-29", profile("300", null), "[Period: All time. Today is 2026-12-29.] Hi");
        assertThat(facts.period()).isEqualTo(new CoachFacts.Period("All time", "2024-02-10", "2026-12-29"));
        assertThat(facts.thisMonth().moneyOut()).isEqualTo("150.00");
        assertThat(facts.thisMonth().budget()).isNull();
        assertThat(facts.lastMonth()).isNull();
        assertThat(facts.changeVsLastMonth()).isNull();
    }

    @Test
    void theThisMonthTagGivesTheSameFactsAsNoTag() {
        spend("2026-11-10", "Transport", "100");
        spend("2026-12-10", "Transport", "150");

        assertThat(ask("2026-12-29", profile("300", "50"),
                        "[Period: This month (2026-12-01 to 2026-12-29). Today is 2026-12-29. Use only entries dated in this period.] Hi"))
                .isEqualTo(on("2026-12-29", profile("300", "50")));
    }
}
