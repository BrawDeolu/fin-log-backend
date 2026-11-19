package com.finlog.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class PlanServiceTest {

    private static final Set<String> CATEGORIES = Set.of(
            "Food & Groceries", "Transport", "Housing & Utilities", "Bills & Subscriptions", "Shopping", "Other");

    @Test
    void matchesLabelsTheOriginalAppMatched() {
        assertThat(PlanService.matchCategories("Food", CATEGORIES)).containsExactly("Food & Groceries");
        assertThat(PlanService.matchCategories("transport", CATEGORIES)).containsExactly("Transport");
        assertThat(PlanService.matchCategories("Shopping", CATEGORIES)).containsExactly("Shopping");
    }

    @Test
    void matchesCommonLabelsByKeyword() {
        assertThat(PlanService.matchCategories("Rent", CATEGORIES)).containsExactly("Housing & Utilities");
        assertThat(PlanService.matchCategories("Data & airtime", CATEGORIES)).containsExactly("Bills & Subscriptions");
        assertThat(PlanService.matchCategories("Fuel", CATEGORIES)).containsExactly("Transport");
    }

    @Test
    void unknownOrBlankLabelsMatchNothing() {
        assertThat(PlanService.matchCategories("Church", CATEGORIES)).isEmpty();
        assertThat(PlanService.matchCategories("  ", CATEGORIES)).isEmpty();
        assertThat(PlanService.matchCategories(null, CATEGORIES)).isEmpty();
    }
}
