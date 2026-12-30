package com.finlog.reminder;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Everything the reminder emails read and write. */
@Repository
@RequiredArgsConstructor
public class ReminderStore {

    /** Someone who may get reminders. {@code timezone} and the state fields may be null. */
    record Candidate(
            UUID userId, String email, String displayName, Instant createdAt, String time, String timezone,
            LocalDate lastSentOn, Instant pausedAt) {
    }

    private final JdbcClient jdbc;

    /** A user without a settings row has the defaults: on, at 20:00. */
    List<Candidate> candidates() {
        return jdbc.sql("""
                        select u.id, u.email, u.created_at, p.display_name, coalesce(n.daily_time, '20:00') as daily_time,
                               n.timezone, s.last_sent_on, s.paused_at
                        from users u
                        left join profiles p on p.user_id = u.id
                        left join notification_settings n on n.user_id = u.id
                        left join reminder_state s on s.user_id = u.id
                        where u.email_verified and not u.disabled and coalesce(n.reminder_email_on, true)
                        order by u.id
                        """)
                .query((rs, i) -> new Candidate(
                        rs.getObject("id", UUID.class),
                        rs.getString("email"),
                        rs.getString("display_name"),
                        instant(rs, "created_at"),
                        rs.getString("daily_time"),
                        rs.getString("timezone"),
                        rs.getObject("last_sent_on", LocalDate.class),
                        instant(rs, "paused_at")))
                .list();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    /** Days, in the user's time zone, with an entry or a "nothing spent" mark. */
    Set<LocalDate> activeDays(UUID userId, ZoneId zone) {
        Set<LocalDate> days = new HashSet<>(jdbc.sql("select day from no_spend_days where user_id = :user")
                .param("user", userId)
                .query(LocalDate.class)
                .list());
        jdbc.sql("select occurred_at from transactions where user_id = :user")
                .param("user", userId)
                .query(Timestamp.class)
                .list()
                .forEach(t -> days.add(t.toInstant().atZone(zone).toLocalDate()));
        return days;
    }

    /** When the user last logged or marked a day; null if never. */
    Instant lastActivityAt(UUID userId) {
        return jdbc.sql("""
                        select greatest(
                            (select max(created_at) from transactions where user_id = :user),
                            (select max(created_at) from no_spend_days where user_id = :user)) as at
                        """)
                .param("user", userId)
                .query((rs, i) -> java.util.Optional.ofNullable(instant(rs, "at")))
                .single()
                .orElse(null);
    }

    String lastCopyKey(UUID userId) {
        return jdbc.sql("select copy_key from reminder_emails where user_id = :user order by sent_at desc limit 1")
                .param("user", userId)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    /** Takes the user's reminder for this day. False when it was already taken. */
    boolean claim(UUID userId, LocalDate day) {
        return jdbc.sql("""
                        insert into reminder_state (user_id, last_sent_on)
                        select id, :day from users where id = :user
                        on conflict (user_id) do update set last_sent_on = excluded.last_sent_on
                        where reminder_state.last_sent_on is null or reminder_state.last_sent_on < excluded.last_sent_on
                        """)
                .param("user", userId)
                .param("day", day)
                .update() == 1;
    }

    /** Gives a claimed day back after a failed send, so the next run tries again. */
    void release(UUID userId, LocalDate previous) {
        jdbc.sql("update reminder_state set last_sent_on = cast(:previous as date) where user_id = :user")
                .param("user", userId)
                .param("previous", previous)
                .update();
    }

    @Transactional
    void sent(UUID userId, String copyKey, int streak, Instant at, boolean pause) {
        jdbc.sql("insert into reminder_emails (id, user_id, sent_at, copy_key, streak)"
                        + " select :id, id, :at, :key, :streak from users where id = :user")
                .param("id", UUID.randomUUID())
                .param("user", userId)
                .param("at", Timestamp.from(at))
                .param("key", copyKey)
                .param("streak", streak)
                .update();
        if (pause) {
            jdbc.sql("update reminder_state set paused_at = :at where user_id = :user")
                    .param("user", userId)
                    .param("at", Timestamp.from(at))
                    .update();
        }
    }

    /** From the link in the email. Repeats, and users who are gone, change nothing. */
    @Transactional
    public void turnOff(UUID userId) {
        int changed = jdbc.sql("""
                        insert into notification_settings (user_id, reminder_email_on)
                        select id, false from users where id = :user
                        on conflict (user_id) do update set reminder_email_on = false, updated_at = now()
                        where notification_settings.reminder_email_on
                        """)
                .param("user", userId)
                .update();
        if (changed == 1) {
            recordOptOut(userId, "email");
        }
    }

    public void recordOptOut(UUID userId, String source) {
        jdbc.sql("insert into reminder_opt_outs (id, user_id, source) values (:id, :user, :source)")
                .param("id", UUID.randomUUID())
                .param("user", userId)
                .param("source", source)
                .update();
    }
}
