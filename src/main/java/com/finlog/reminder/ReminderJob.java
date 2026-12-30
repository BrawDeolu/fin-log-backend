package com.finlog.reminder;

import com.finlog.mail.EmailSender;
import com.finlog.transaction.PeriodTotals;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Emails people who haven't logged today, at their reminder time in their own time zone, at most once a day. After
 * {@value #QUIET_DAYS} days of nothing they get one last email, then none until they log again.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReminderJob {

    static final int QUIET_DAYS = 14;
    /** After downtime, reminders up to this late still go out. */
    private static final Duration CATCH_UP = Duration.ofHours(2);
    /** The day's last run. A later reminder time counts as this one, or its first run would be tomorrow. */
    private static final LocalTime LAST_RUN = LocalTime.of(23, 45);
    /** Resend allows a couple of requests a second, shared with sign-in emails. */
    private static final long PAUSE_BETWEEN_EMAILS_MS = 600;

    private final ReminderStore store;
    private final ReminderEmail reminderEmail;
    private final EmailSender emailSender;

    @Scheduled(cron = "${finlog.reminders.cron}")
    public void run() {
        int sent = run(Instant.now(), PAUSE_BETWEEN_EMAILS_MS);
        if (sent > 0) {
            log.info("Sent {} log reminder emails", sent);
        }
    }

    /** Returns how many emails were sent. */
    public int run(Instant now, long pauseMs) {
        int sent = 0;
        for (ReminderStore.Candidate user : store.candidates()) {
            try {
                if (remind(user, now)) {
                    sent++;
                    Thread.sleep(pauseMs);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return sent;
            } catch (RuntimeException e) {
                // One person's problem must not stop everyone else's reminder.
                log.warn("Could not send the log reminder for user {}: {}", user.userId(), e.getMessage());
            }
        }
        return sent;
    }

    private boolean remind(ReminderStore.Candidate user, Instant now) {
        ZoneId zone = zone(user.timezone());
        LocalDate today = now.atZone(zone).toLocalDate();
        if (!isDue(user.time(), zone, now)
                || (user.lastSentOn() != null && !user.lastSentOn().isBefore(today))) {
            return false;
        }
        Instant lastActivity = store.lastActivityAt(user.userId());
        if (user.pausedAt() != null && (lastActivity == null || !lastActivity.isAfter(user.pausedAt()))) {
            return false;
        }
        Set<LocalDate> active = store.activeDays(user.userId(), zone);
        if (active.contains(today)) {
            return false;
        }

        // Someone who never logged is counted from the day they joined.
        LocalDate lastSeen = (lastActivity == null ? user.createdAt() : lastActivity).atZone(zone).toLocalDate();
        boolean last = ChronoUnit.DAYS.between(lastSeen, today) >= QUIET_DAYS;
        int streak = last ? 0 : Streaks.endingOn(today.minusDays(1), active);
        ReminderCopy copy = last ? ReminderCopy.LAST : ReminderCopy.forStreak(streak, store.lastCopyKey(user.userId()));

        if (!store.claim(user.userId(), today)) {
            return false;
        }
        try {
            // The key makes a retry after an unclear failure safe: Resend delivers it once.
            emailSender.send(reminderEmail.build(
                    user.userId(), user.email(), user.displayName(), streak, copy, "reminder-" + user.userId() + "-" + today));
        } catch (RuntimeException e) {
            store.release(user.userId(), user.lastSentOn());
            throw e;
        }
        store.sent(user.userId(), copy.key(), streak, now, last);
        return true;
    }

    static boolean isDue(String time, ZoneId zone, Instant now) {
        LocalTime at = LocalTime.parse(time);
        ZonedDateTime local = now.atZone(zone);
        Instant due = local.toLocalDate().atTime(at.isAfter(LAST_RUN) ? LAST_RUN : at).atZone(zone).toInstant();
        return !now.isBefore(due) && now.isBefore(due.plus(CATCH_UP));
    }

    private static ZoneId zone(String name) {
        try {
            return name == null ? PeriodTotals.ZONE : ZoneId.of(name);
        } catch (DateTimeException e) {
            return PeriodTotals.ZONE;
        }
    }
}
