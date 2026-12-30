package com.finlog.admin;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Whether the log reminder emails help or annoy. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReminderStatsService {

    /**
     * {@code loggedWithin3h}: reminders followed by an entry or a "nothing spent" mark within 3 hours;
     * {@code loggedShare} is that divided by {@code sent} (0 to 1).
     */
    public record Day(LocalDate date, long sent, long loggedWithin3h, double loggedShare, long optOuts) {
    }

    public record ReminderStats(long sent, long loggedWithin3h, double loggedShare, long optOuts, List<Day> days) {
    }

    private final JdbcClient jdbc;

    public ReminderStats stats(LocalDate from, LocalDate to) {
        AdminTime.checkRange(from, to);
        Map<LocalDate, long[]> sends = new HashMap<>();
        jdbc.sql("""
                        select %s as day, count(*) as sent,
                               count(*) filter (where exists (
                                       select 1 from transactions t where t.user_id = r.user_id
                                         and t.created_at >= r.sent_at and t.created_at < r.sent_at + interval '3 hours')
                                   or exists (
                                       select 1 from no_spend_days d where d.user_id = r.user_id
                                         and d.created_at >= r.sent_at and d.created_at < r.sent_at + interval '3 hours')) as logged
                        from reminder_emails r
                        where r.sent_at >= :s and r.sent_at < :e
                        group by 1
                        """.formatted(AdminTime.bucketKey("r.sent_at", "day")))
                .param("s", Timestamp.from(AdminTime.start(from)))
                .param("e", Timestamp.from(AdminTime.endOf(to)))
                .query(rs -> {
                    sends.put(rs.getObject("day", LocalDate.class), new long[] {rs.getLong("sent"), rs.getLong("logged")});
                });
        Map<LocalDate, Long> optOuts = new HashMap<>();
        jdbc.sql("select " + AdminTime.bucketKey("at", "day") + " as day, count(*) as n from reminder_opt_outs"
                        + " where at >= :s and at < :e group by 1")
                .param("s", Timestamp.from(AdminTime.start(from)))
                .param("e", Timestamp.from(AdminTime.endOf(to)))
                .query(rs -> {
                    optOuts.put(rs.getObject("day", LocalDate.class), rs.getLong("n"));
                });

        List<Day> days = AdminTime.buckets(from, to, "day").stream()
                .map(d -> {
                    long[] row = sends.getOrDefault(d, new long[2]);
                    return new Day(d, row[0], row[1], share(row[1], row[0]), optOuts.getOrDefault(d, 0L));
                })
                .toList();
        long sent = days.stream().mapToLong(Day::sent).sum();
        long logged = days.stream().mapToLong(Day::loggedWithin3h).sum();
        return new ReminderStats(sent, logged, share(logged, sent), days.stream().mapToLong(Day::optOuts).sum(), days);
    }

    private static double share(long part, long whole) {
        return whole == 0 ? 0.0 : Math.round(part * 10000.0 / whole) / 10000.0;
    }
}
