package com.finlog.reminder;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.HashSet;
import java.util.Set;

/** The logging streak, by the same rules as the app ({@code src/lib/streak.ts} in the frontend). */
final class Streaks {

    private Streaks() {
    }

    /**
     * Days in a row up to and including {@code last}. {@code active}: days with an entry or a "nothing spent" mark.
     * One missed day in each Monday-to-Sunday week is forgiven when the day before it is active; it adds nothing.
     */
    static int endingOn(LocalDate last, Set<LocalDate> active) {
        Set<LocalDate> frozenWeeks = new HashSet<>();
        int streak = 0;
        for (LocalDate day = last; ; day = day.minusDays(1)) {
            if (active.contains(day)) {
                streak++;
            } else if (streak == 0
                    || !active.contains(day.minusDays(1))
                    || !frozenWeeks.add(day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))) {
                return streak;
            }
        }
    }
}
