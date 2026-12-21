package com.finlog.admin;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FunnelService {

    public record Counts(
            long visits, long appClicks, long downloads, long signups, long confirmed, long onboarded, long loggers,
            long entries, Long voiceEntries) {
        static final Counts ZERO = new Counts(0, 0, 0, 0, 0, 0, 0, 0, 0L);
    }

    public record SeriesRow(
            LocalDate date, long visits, long appClicks, long downloads, long signups, long confirmed,
            long onboarded, long loggers, long entries, Long voiceEntries) {
        static SeriesRow of(LocalDate date, Counts c) {
            return new SeriesRow(date, c.visits(), c.appClicks(), c.downloads(), c.signups(), c.confirmed(),
                    c.onboarded(), c.loggers(), c.entries(), c.voiceEntries());
        }
    }

    public record Joined(long visitsThatSignedUp) {
    }

    public record Funnel(
            LocalDate from, LocalDate to, String bucket, Counts totals, Counts previous, List<SeriesRow> series,
            Joined joined) {
    }

    public record SourceRow(String source, long visits, long signups) {
    }

    public record DeviceRow(String device, long visits, long signups) {
    }

    public record Sources(List<SourceRow> bySource, List<DeviceRow> byDevice) {
    }

    public record ClickRow(String name, long clicks, long visitors) {
    }

    public record OnboardingStep(String step, long reached) {
    }

    public record Onboarding(long accounts, List<OnboardingStep> steps) {
    }

    private static final String SOURCE_EXPR = "lower(coalesce(nullif(%1$s.utm_source, ''), nullif(%1$s.referrer, ''), 'direct'))";
    private static final LocalDate TOTAL_KEY = LocalDate.of(1970, 1, 1);

    private final JdbcClient jdbc;

    public Funnel funnel(LocalDate from, LocalDate to, String rawBucket) {
        AdminTime.checkRange(from, to);
        String bucket = AdminTime.checkBucket(rawBucket);

        long days = ChronoUnit.DAYS.between(from, to) + 1;
        Counts totals = counts(from, to, null).getOrDefault(TOTAL_KEY, Counts.ZERO);
        Counts previous = counts(from.minusDays(days), from.minusDays(1), null).getOrDefault(TOTAL_KEY, Counts.ZERO);

        Map<LocalDate, Counts> perBucket = counts(from, to, bucket);
        List<SeriesRow> series = new ArrayList<>();
        for (LocalDate start : AdminTime.buckets(from, to, bucket)) {
            series.add(SeriesRow.of(start, perBucket.getOrDefault(start, Counts.ZERO)));
        }

        long joined = jdbc.sql("""
                        select count(distinct e.visitor_id) from events e
                        join visitor_links vl on vl.visitor_id = e.visitor_id
                        join users u on u.id = vl.user_id
                        where e.type = 'page_view' and e.received_at >= :s and e.received_at < :e
                          and u.created_at >= :s and u.created_at < :e
                        """)
                .param("s", ts(from)).param("e", ts(to.plusDays(1)))
                .query(Long.class).single();
        return new Funnel(from, to, bucket, totals, previous, series, new Joined(joined));
    }

    /** Counts per bucket (or one total under {@link #TOTAL_KEY} when {@code bucket} is null) for from..to. */
    private Map<LocalDate, Counts> counts(LocalDate from, LocalDate to, String bucket) {
        Timestamp s = ts(from);
        Timestamp e = ts(to.plusDays(1));
        Map<LocalDate, long[]> acc = new HashMap<>();

        jdbc.sql("select " + AdminTime.bucketKey("received_at", bucket) + " as k,"
                        + " count(distinct visitor_id) filter (where type = 'page_view') as visits,"
                        + " count(distinct visitor_id) filter (where type = 'click' and"
                        + "   (starts_with(name, 'sign_up@') or starts_with(name, 'sign_in@'))) as clicks,"
                        + " count(distinct visitor_id) filter (where type in ('install', 'first_open')) as downloads"
                        + " from events where received_at >= :s and received_at < :e group by 1")
                .param("s", s).param("e", e)
                .query((rs, n) -> {
                    long[] a = acc.computeIfAbsent(rs.getObject("k", LocalDate.class), k -> new long[9]);
                    a[0] = rs.getLong("visits");
                    a[1] = rs.getLong("clicks");
                    a[2] = rs.getLong("downloads");
                    return null;
                }).list();

        jdbc.sql("select " + AdminTime.bucketKey("u.created_at", bucket) + " as k, count(*) as signups,"
                        + " count(*) filter (where u.email_verified) as confirmed,"
                        + " count(*) filter (where p.onboarded) as onboarded"
                        + " from users u left join profiles p on p.user_id = u.id"
                        + " where u.created_at >= :s and u.created_at < :e group by 1")
                .param("s", s).param("e", e)
                .query((rs, n) -> {
                    long[] a = acc.computeIfAbsent(rs.getObject("k", LocalDate.class), k -> new long[9]);
                    a[3] = rs.getLong("signups");
                    a[4] = rs.getLong("confirmed");
                    a[5] = rs.getLong("onboarded");
                    return null;
                }).list();

        jdbc.sql("select " + AdminTime.bucketKey("created_at", bucket) + " as k,"
                        + " count(distinct user_id) as loggers, count(*) as entries,"
                        + " count(*) filter (where via = 'voice') as voice"
                        + " from transactions where created_at >= :s and created_at < :e group by 1")
                .param("s", s).param("e", e)
                .query((rs, n) -> {
                    long[] a = acc.computeIfAbsent(rs.getObject("k", LocalDate.class), k -> new long[9]);
                    a[6] = rs.getLong("loggers");
                    a[7] = rs.getLong("entries");
                    a[8] = rs.getLong("voice");
                    return null;
                }).list();

        Map<LocalDate, Counts> result = new HashMap<>();
        acc.forEach((k, a) -> result.put(k, new Counts(a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[8])));
        return result;
    }

    /** Visits and sign-ups by source, and by device. A sign-up takes the source and device of its linked visit. */
    public Sources sources(LocalDate from, LocalDate to) {
        AdminTime.checkRange(from, to);
        Timestamp s = ts(from);
        Timestamp e = ts(to.plusDays(1));

        Map<String, long[]> bySource = new LinkedHashMap<>();
        jdbc.sql("select src, count(*) as c from (select distinct on (visitor_id) "
                        + SOURCE_EXPR.formatted("e") + " as src from events e"
                        + " where type = 'page_view' and received_at >= :s and received_at < :e"
                        + " order by visitor_id, received_at) v group by src")
                .param("s", s).param("e", e)
                .query((rs, n) -> {
                    bySource.computeIfAbsent(rs.getString("src"), k -> new long[2])[0] = rs.getLong("c");
                    return null;
                }).list();
        jdbc.sql("select src, count(*) as c from users u join visitor_links vl on vl.user_id = u.id"
                        + " join lateral (select " + SOURCE_EXPR.formatted("f") + " as src from events f"
                        + "   where f.visitor_id = vl.visitor_id order by f.received_at limit 1) first_event on true"
                        + " where u.created_at >= :s and u.created_at < :e group by src")
                .param("s", s).param("e", e)
                .query((rs, n) -> {
                    bySource.computeIfAbsent(rs.getString("src"), k -> new long[2])[1] = rs.getLong("c");
                    return null;
                }).list();

        Map<String, long[]> byDevice = new LinkedHashMap<>();
        jdbc.sql("select device, count(*) as c from (select distinct on (visitor_id) device from events"
                        + " where type = 'page_view' and device is not null"
                        + "   and received_at >= :s and received_at < :e"
                        + " order by visitor_id, received_at) v group by device")
                .param("s", s).param("e", e)
                .query((rs, n) -> {
                    byDevice.computeIfAbsent(rs.getString("device"), k -> new long[2])[0] = rs.getLong("c");
                    return null;
                }).list();
        jdbc.sql("select device, count(*) as c from users u join visitor_links vl on vl.user_id = u.id"
                        + " join lateral (select f.device from events f where f.visitor_id = vl.visitor_id"
                        + "   and f.device is not null order by f.received_at limit 1) first_event on true"
                        + " where u.created_at >= :s and u.created_at < :e group by device")
                .param("s", s).param("e", e)
                .query((rs, n) -> {
                    byDevice.computeIfAbsent(rs.getString("device"), k -> new long[2])[1] = rs.getLong("c");
                    return null;
                }).list();

        List<SourceRow> sources = bySource.entrySet().stream()
                .map(en -> new SourceRow(en.getKey(), en.getValue()[0], en.getValue()[1]))
                .sorted(java.util.Comparator.comparingLong(SourceRow::visits).reversed()
                        .thenComparing(java.util.Comparator.comparingLong(SourceRow::signups).reversed())
                        .thenComparing(SourceRow::source))
                .toList();
        List<DeviceRow> devices = byDevice.entrySet().stream()
                .map(en -> new DeviceRow(en.getKey(), en.getValue()[0], en.getValue()[1]))
                .sorted(java.util.Comparator.comparingLong(DeviceRow::visits).reversed()
                        .thenComparing(DeviceRow::device))
                .toList();
        return new Sources(sources, devices);
    }

    /** Landing page clicks by name (what@where), most clicked first. */
    public List<ClickRow> clicks(LocalDate from, LocalDate to) {
        AdminTime.checkRange(from, to);
        return jdbc.sql("select name, count(*) as clicks, count(distinct visitor_id) as visitors from events"
                        + " where type = 'click' and source = 'landing' and name is not null"
                        + "   and received_at >= :s and received_at < :e"
                        + " group by name order by clicks desc, name")
                .param("s", ts(from)).param("e", ts(to.plusDays(1)))
                .query((rs, n) -> new ClickRow(rs.getString("name"), rs.getLong("clicks"), rs.getLong("visitors")))
                .list();
    }

    /** For accounts created in the period: how many reached each onboarding step. */
    public Onboarding onboarding(LocalDate from, LocalDate to) {
        AdminTime.checkRange(from, to);
        Timestamp s = ts(from);
        Timestamp e = ts(to.plusDays(1));
        long accounts = jdbc.sql("select count(*) from users where created_at >= :s and created_at < :e")
                .param("s", s).param("e", e).query(Long.class).single();
        Map<String, Long> reached = new HashMap<>();
        jdbc.sql("select ev.name, count(distinct ev.user_id) as c from events ev join users u on u.id = ev.user_id"
                        + " where ev.type = 'onboarding_step' and u.created_at >= :s and u.created_at < :e"
                        + " group by ev.name")
                .param("s", s).param("e", e)
                .query((rs, n) -> reached.put(rs.getString("name"), rs.getLong("c")))
                .list();
        List<OnboardingStep> steps = new ArrayList<>();
        for (String step : List.of("1", "2", "3", "4", "5", "6", "7", "done")) {
            steps.add(new OnboardingStep(step, reached.getOrDefault(step, 0L)));
        }
        return new Onboarding(accounts, steps);
    }

    private static Timestamp ts(LocalDate startOfDay) {
        return Timestamp.from(AdminTime.start(startOfDay));
    }
}
