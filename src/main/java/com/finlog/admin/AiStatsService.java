package com.finlog.admin;

import com.finlog.ai.AiPrices;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AiStatsService {

    private static final List<String> FEATURES = List.of("log", "advice", "transcribe");

    public record AiTotals(
            long calls, long failures, long avgMs, long inputTokens, long outputTokens, double audioSeconds,
            double costUsd) {
    }

    public record SeriesRow(
            LocalDate date, long calls, long failures, long avgMs, long inputTokens, long outputTokens,
            double audioSeconds, double costUsd) {
    }

    public record TopError(String message, long count) {
    }

    public record FeatureStats(String feature, AiTotals totals, List<SeriesRow> series, List<TopError> topErrors) {
    }

    public record TopUser(UUID userId, String email, long calls, double costUsd) {
    }

    public record CategoryAccuracy(long entries, long changed) {
    }

    public record AiStats(
            LocalDate from, LocalDate to, String bucket, List<FeatureStats> byFeature, List<TopUser> topUsers,
            CategoryAccuracy categoryAccuracy) {
    }

    /** Running sums that can be added up across buckets and models. */
    private static final class Sum {
        long calls;
        long failures;
        long ms;
        long in;
        long out;
        double audio;
        double cost;

        void add(long calls, long failures, long ms, long in, long out, double audio, double cost) {
            this.calls += calls;
            this.failures += failures;
            this.ms += ms;
            this.in += in;
            this.out += out;
            this.audio += audio;
            this.cost += cost;
        }

        long avgMs() {
            return calls == 0 ? 0 : Math.round((double) ms / calls);
        }
    }

    private final JdbcClient jdbc;
    private final AiPrices prices;

    public AiStats stats(LocalDate from, LocalDate to, String rawBucket) {
        AdminTime.checkRange(from, to);
        String bucket = AdminTime.checkBucket(rawBucket);
        Timestamp s = Timestamp.from(AdminTime.start(from));
        Timestamp e = Timestamp.from(AdminTime.endOf(to));

        Map<String, Sum> totals = new HashMap<>();
        Map<String, Map<LocalDate, Sum>> series = new HashMap<>();
        jdbc.sql("select feature, " + AdminTime.bucketKey("at", bucket) + " as k, model, count(*) as calls,"
                        + " count(*) filter (where not success) as failures, coalesce(sum(duration_ms), 0) as ms,"
                        + " coalesce(sum(input_tokens), 0) as i, coalesce(sum(output_tokens), 0) as o,"
                        + " coalesce(sum(audio_seconds), 0) as a"
                        + " from ai_calls where at >= :s and at < :e group by 1, 2, 3")
                .param("s", s).param("e", e)
                .query((rs, n) -> {
                    double cost = prices.costUsd(rs.getString("model"), rs.getLong("i"), rs.getLong("o"), rs.getDouble("a"));
                    String feature = rs.getString("feature");
                    LocalDate key = rs.getObject("k", LocalDate.class);
                    for (Sum sum : new Sum[] {
                        totals.computeIfAbsent(feature, f -> new Sum()),
                        series.computeIfAbsent(feature, f -> new HashMap<>()).computeIfAbsent(key, k -> new Sum())}) {
                        sum.add(rs.getLong("calls"), rs.getLong("failures"), rs.getLong("ms"), rs.getLong("i"),
                                rs.getLong("o"), rs.getDouble("a"), cost);
                    }
                    return null;
                }).list();

        Map<String, List<TopError>> errors = new HashMap<>();
        jdbc.sql("select feature, error, count(*) as c from ai_calls where not success and at >= :s and at < :e"
                        + " group by feature, error order by c desc, error")
                .param("s", s).param("e", e)
                .query((rs, n) -> {
                    List<TopError> list = errors.computeIfAbsent(rs.getString("feature"), f -> new ArrayList<>());
                    if (list.size() < 5) {
                        String message = rs.getString("error");
                        list.add(new TopError(message == null ? "Unknown error" : message, rs.getLong("c")));
                    }
                    return null;
                }).list();

        List<FeatureStats> byFeature = new ArrayList<>();
        List<LocalDate> buckets = AdminTime.buckets(from, to, bucket);
        for (String feature : FEATURES) {
            Map<LocalDate, Sum> perBucket = series.getOrDefault(feature, Map.of());
            List<SeriesRow> rows = new ArrayList<>();
            for (LocalDate b : buckets) {
                Sum x = perBucket.getOrDefault(b, new Sum());
                rows.add(new SeriesRow(b, x.calls, x.failures, x.avgMs(), x.in, x.out, round(x.audio), cost(x.cost)));
            }
            Sum t = totals.getOrDefault(feature, new Sum());
            byFeature.add(new FeatureStats(
                    feature,
                    new AiTotals(t.calls, t.failures, t.avgMs(), t.in, t.out, round(t.audio), cost(t.cost)),
                    rows,
                    errors.getOrDefault(feature, List.of())));
        }

        return new AiStats(from, to, bucket, byFeature, topUsers(s, e), categoryAccuracy(s, e));
    }

    private List<TopUser> topUsers(Timestamp s, Timestamp e) {
        Map<UUID, Sum> perUser = new LinkedHashMap<>();
        jdbc.sql("select user_id, model, count(*) as calls, coalesce(sum(input_tokens), 0) as i,"
                        + " coalesce(sum(output_tokens), 0) as o, coalesce(sum(audio_seconds), 0) as a"
                        + " from ai_calls where user_id is not null and at >= :s and at < :e group by user_id, model")
                .param("s", s).param("e", e)
                .query((rs, n) -> {
                    double cost = prices.costUsd(rs.getString("model"), rs.getLong("i"), rs.getLong("o"), rs.getDouble("a"));
                    perUser.computeIfAbsent(rs.getObject("user_id", UUID.class), k -> new Sum())
                            .add(rs.getLong("calls"), 0, 0, 0, 0, 0, cost);
                    return null;
                }).list();
        List<Map.Entry<UUID, Sum>> top = perUser.entrySet().stream()
                .sorted(Comparator.<Map.Entry<UUID, Sum>>comparingDouble(en -> en.getValue().cost).reversed()
                        .thenComparing(Comparator.<Map.Entry<UUID, Sum>>comparingLong(en -> en.getValue().calls).reversed()))
                .limit(20)
                .toList();
        if (top.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> emails = new HashMap<>();
        jdbc.sql("select id, email from users where id in (:ids)")
                .param("ids", top.stream().map(Map.Entry::getKey).toList())
                .query((rs, n) -> emails.put(rs.getObject("id", UUID.class), rs.getString("email")))
                .list();
        return top.stream()
                .filter(en -> emails.containsKey(en.getKey()))
                .map(en -> new TopUser(en.getKey(), emails.get(en.getKey()), en.getValue().calls, cost(en.getValue().cost)))
                .toList();
    }

    private CategoryAccuracy categoryAccuracy(Timestamp s, Timestamp e) {
        return jdbc.sql("select count(*) as entries, count(*) filter (where category_changed_at is not null) as changed"
                        + " from transactions where created_at >= :s and created_at < :e")
                .param("s", s).param("e", e)
                .query((rs, n) -> new CategoryAccuracy(rs.getLong("entries"), rs.getLong("changed")))
                .single();
    }

    private static double cost(double usd) {
        return Math.round(usd * 1_000_000.0) / 1_000_000.0;
    }

    private static double round(double seconds) {
        return Math.round(seconds * 100.0) / 100.0;
    }
}
