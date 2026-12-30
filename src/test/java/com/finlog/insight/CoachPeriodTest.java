package com.finlog.insight;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CoachPeriodTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-12-29");

    @Test
    void readsTheTagAndLeavesTheQuestion() {
        var asked = CoachPeriod.read(
                "[Period: Last month (2026-11-01 to 2026-11-30). Today is 2026-12-29. Use only entries dated in this period.] How [much]?",
                TODAY);
        assertThat(asked.text()).isEqualTo("How [much]?");
        assertThat(asked.period())
                .isEqualTo(new CoachPeriod("Last month", LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30")));
        assertThat(CoachPeriod.read("[Period: All time. Today is 2026-12-29.] Hi", TODAY).period().isAllTime()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Hi",
        "[Period: X (2026-13-01 to 2026-13-40). a] Hi",
        "[Period: X (2026-12-20 to 2026-12-01). a] Hi",
        "[Period: X (2026-12-01 to 2099-12-01). a] Hi"
    })
    void noTagOrBadDatesMeanThisMonth(String question) {
        var asked = CoachPeriod.read(question, TODAY);
        assertThat(asked.text()).isEqualTo("Hi");
        assertThat(asked.period()).isEqualTo(CoachPeriod.thisMonth(TODAY));
    }

    @ParameterizedTest
    @CsvSource({
        "2026-12-01,2026-12-29,2026-11-01,2026-11-29",
        "2026-12-01,2026-12-31,2026-11-01,2026-11-30",
        "2026-11-01,2026-11-30,2026-10-01,2026-10-31",
        "2026-09-01,2026-11-30,2026-06-01,2026-08-31",
        "2026-10-01,2026-12-29,2026-07-01,2026-09-29",
        "2026-09-30,2026-12-29,2026-07-01,2026-09-29",
    })
    void comparesWithThePeriodBefore(LocalDate from, LocalDate to, LocalDate beforeFrom, LocalDate beforeTo) {
        assertThat(new CoachPeriod("X", from, to).before()).isEqualTo(new CoachPeriod(null, beforeFrom, beforeTo));
    }
}
