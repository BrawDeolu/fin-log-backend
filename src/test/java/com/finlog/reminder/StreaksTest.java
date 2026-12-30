package com.finlog.reminder;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StreaksTest {

    /** Days of December 2026; the 7th, 14th, 21st and 28th are Mondays. */
    @ParameterizedTest
    @CsvSource({
        "29, '', 0",
        "29, '29', 1",
        "29, '27 28 29', 3",
        "29, '27 28', 0",          // yesterday missed: nothing to freeze yet
        "29, '26 27 29', 3",       // the 28th is frozen and adds nothing
        "29, '26 29', 1",          // two missed days in a row
        "27, '21 23 25 26 27', 4", // the 24th uses the week's freeze, so the 22nd ends it
        "29, '26 27 29 24', 4",    // the 28th and the 25th are in different weeks
        "22, '18 19 20 22', 4",    // Monday frozen, the Sunday before still counts
    })
    void followsTheAppsRules(int last, String active, int expected) {
        Set<LocalDate> days = Arrays.stream(active.split(" ")).filter(s -> !s.isEmpty())
                .map(d -> LocalDate.of(2026, 12, Integer.parseInt(d))).collect(Collectors.toSet());
        assertThat(Streaks.endingOn(LocalDate.of(2026, 12, last), days)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "20:00, Africa/Lagos, 2026-12-29T18:59:00Z, false",
        "20:00, Africa/Lagos, 2026-12-29T19:00:00Z, true",
        "20:00, Africa/Lagos, 2026-12-29T20:59:00Z, true",
        "20:00, Africa/Lagos, 2026-12-29T21:00:00Z, false",
        "20:00, America/New_York, 2026-12-30T01:00:00Z, true",
        "23:55, Africa/Lagos, 2026-12-29T22:45:00Z, true",
        "23:55, Africa/Lagos, 2026-12-29T23:00:00Z, false",
    })
    void isDueForTwoHoursFromTheReminderTime(String time, String zone, Instant now, boolean due) {
        assertThat(ReminderJob.isDue(time, ZoneId.of(zone), now)).isEqualTo(due);
    }
}
