package com.finlog.admin;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The dashboard home screen. Week and month are "to date": Monday (or the 1st) up to the chosen day, compared
 * with the same number of days at the start of the previous week or month.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OverviewService {

    public record Compared(Number value, Number previous) {
    }

    public record Signups(
            Compared today, Compared week, Compared month, Compared confirmedToday, Compared confirmedWeek,
            Compared confirmedMonth) {
    }

    public record ActiveUsers(Compared daily, Compared weekly, Compared monthly) {
    }

    public record EntriesToday(Compared total, Compared voice) {
    }

    public record Overview(
            LocalDate date, Signups signups, ActiveUsers activeUsers, EntriesToday entriesToday,
            Compared setupCompletion30d) {
    }

    private record Span(LocalDate from, LocalDate to) {
    }

    private final JdbcClient jdbc;

    public Overview get(LocalDate requested) {
        LocalDate date = requested == null ? AdminTime.today() : requested;

        Span today = new Span(date, date);
        Span yesterday = new Span(date.minusDays(1), date.minusDays(1));
        LocalDate monday = AdminTime.bucketStart(date, "week");
        Span week = new Span(monday, date);
        Span prevWeek = shift(week, monday.minusWeeks(1));
        LocalDate first = date.withDayOfMonth(1);
        Span month = new Span(first, date);
        LocalDate prevFirst = first.minusMonths(1);
        Span prevMonth = new Span(
                prevFirst, min(prevFirst.plusDays(ChronoUnit.DAYS.between(first, date)), prevFirst.withDayOfMonth(prevFirst.lengthOfMonth())));

        Signups signups = new Signups(
                cmp(accounts(today, false), accounts(yesterday, false)),
                cmp(accounts(week, false), accounts(prevWeek, false)),
                cmp(accounts(month, false), accounts(prevMonth, false)),
                cmp(accounts(today, true), accounts(yesterday, true)),
                cmp(accounts(week, true), accounts(prevWeek, true)),
                cmp(accounts(month, true), accounts(prevMonth, true)));

        Span last7 = new Span(date.minusDays(6), date);
        Span before7 = new Span(date.minusDays(13), date.minusDays(7));
        Span last30 = new Span(date.minusDays(29), date);
        Span before30 = new Span(date.minusDays(59), date.minusDays(30));
        ActiveUsers active = new ActiveUsers(
                cmp(loggers(today), loggers(yesterday)),
                cmp(loggers(last7), loggers(before7)),
                cmp(loggers(last30), loggers(before30)));

        EntriesToday entries = new EntriesToday(
                cmp(entries(today, false), entries(yesterday, false)),
                cmp(entries(today, true), entries(yesterday, true)));

        Compared setup = new Compared(setupShare(last30), setupShare(before30));
        return new Overview(date, signups, active, entries, setup);
    }

    private static Span shift(Span span, LocalDate newFrom) {
        long days = ChronoUnit.DAYS.between(span.from(), span.to());
        return new Span(newFrom, newFrom.plusDays(days));
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static Compared cmp(long value, long previous) {
        return new Compared(value, previous);
    }

    private long accounts(Span span, boolean confirmedOnly) {
        return jdbc.sql("select count(*) from users where created_at >= :s and created_at < :e"
                        + (confirmedOnly ? " and email_verified" : ""))
                .param("s", ts(span.from())).param("e", ts(span.to().plusDays(1)))
                .query(Long.class).single();
    }

    private long loggers(Span span) {
        return jdbc.sql("select count(distinct user_id) from transactions where created_at >= :s and created_at < :e")
                .param("s", ts(span.from())).param("e", ts(span.to().plusDays(1)))
                .query(Long.class).single();
    }

    private long entries(Span span, boolean voiceOnly) {
        return jdbc.sql("select count(*) from transactions where created_at >= :s and created_at < :e"
                        + (voiceOnly ? " and via = 'voice'" : ""))
                .param("s", ts(span.from())).param("e", ts(span.to().plusDays(1)))
                .query(Long.class).single();
    }

    /** Share (0 to 1) of accounts created in the span that finished setup. */
    private double setupShare(Span span) {
        var row = jdbc.sql("select count(*) as total, count(*) filter (where p.onboarded) as done"
                        + " from users u left join profiles p on p.user_id = u.id"
                        + " where u.created_at >= :s and u.created_at < :e")
                .param("s", ts(span.from())).param("e", ts(span.to().plusDays(1)))
                .query((rs, n) -> new long[] {rs.getLong("total"), rs.getLong("done")})
                .single();
        return row[0] == 0 ? 0.0 : Math.round(row[1] * 10000.0 / row[0]) / 10000.0;
    }

    private static Timestamp ts(LocalDate day) {
        return Timestamp.from(AdminTime.start(day));
    }
}
