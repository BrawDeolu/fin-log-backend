package com.finlog.insight;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The period picked on the Insights screen. The app sends it as a tag at the start of the question, e.g.
 * {@code [Period: Last month (2026-11-01 to 2026-11-30). Today is 2026-12-29.] How can I save more?}
 * Both days are included; {@code from} and {@code to} are null for all time.
 */
record CoachPeriod(String label, LocalDate from, LocalDate to) {

    private static final Pattern TAG = Pattern.compile(
            "^\\[Period: ([^(.\\]]+?)(?: \\((\\d{4}-\\d{2}-\\d{2}) to (\\d{4}-\\d{2}-\\d{2})\\))?\\.[^\\]]*\\]\\s*");

    /** {@code text} is the question without its tag. */
    record Question(CoachPeriod period, String text) {
    }

    static CoachPeriod thisMonth(LocalDate today) {
        return new CoachPeriod("This month", today.withDayOfMonth(1), today);
    }

    /** No tag (older apps) or dates that make no sense: this month. */
    static Question read(String question, LocalDate today) {
        Matcher tag = TAG.matcher(question);
        if (!tag.find()) {
            return new Question(thisMonth(today), question);
        }
        String text = question.substring(tag.end()).trim();
        if (tag.group(2) == null) {
            return new Question(new CoachPeriod(tag.group(1), null, null), text);
        }
        try {
            LocalDate from = LocalDate.parse(tag.group(2));
            LocalDate to = LocalDate.parse(tag.group(3));
            // The person's clock can be a day ahead of ours.
            boolean sensible = from.getYear() >= 1970 && !from.isAfter(to) && !to.isAfter(today.plusDays(1));
            return new Question(sensible ? new CoachPeriod(tag.group(1), from, to) : thisMonth(today), text);
        } catch (DateTimeException e) {
            return new Question(thisMonth(today), text);
        }
    }

    boolean isAllTime() {
        return from == null;
    }

    /** The running month up to today, allowing for a clock a day off ours. */
    boolean isCurrentMonth(LocalDate today) {
        return !isAllTime() && from.equals(today.withDayOfMonth(1)) && !to.isBefore(today.minusDays(1));
    }

    /** Starts on the 1st and stays in that month, so monthly budgets apply to it. */
    boolean isOneMonth() {
        return !isAllTime() && from.getDayOfMonth() == 1 && from.withDayOfMonth(from.lengthOfMonth()).compareTo(to) >= 0;
    }

    /**
     * What to compare with. A period starting on the 1st goes back whole months and stops on the same day (or at
     * the month's end when this one does); any other goes back by its own length. Null for all time.
     */
    CoachPeriod before() {
        if (isAllTime()) {
            return null;
        }
        if (from.getDayOfMonth() != 1) {
            long days = to.toEpochDay() - from.toEpochDay() + 1;
            return new CoachPeriod(null, from.minusDays(days), from.minusDays(1));
        }
        int months = (to.getYear() - from.getYear()) * 12 + to.getMonthValue() - from.getMonthValue() + 1;
        boolean wholeMonths = to.getDayOfMonth() == to.lengthOfMonth();
        return new CoachPeriod(
                null, from.minusMonths(months), wholeMonths ? from.minusDays(1) : to.minusMonths(months));
    }
}
