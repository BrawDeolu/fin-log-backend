package com.finlog.admin;

import com.finlog.common.ServerErrorTracker;
import com.finlog.config.FinLogProperties;
import com.finlog.fx.FxService;
import com.finlog.install.InstallStatusResponse;
import com.finlog.install.InstallStatusService;
import com.finlog.mail.EmailSender;
import com.finlog.transcribe.TranscribeService;
import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Never throws: a part that can't be checked reports {@code down}. */
@Slf4j
@Service
@RequiredArgsConstructor
public class StatusService {

    public record Check(String status, String note) {
    }

    public record Database(String status, String note, Integer migrationsApplied, Integer migrationsPending) {
    }

    public record Email(String status, String note, Instant lastSentAt, long failures24h) {
    }

    public record Rates(String status, String note, Instant lastFetchedAt, boolean servingCached) {
    }

    public record Ai(String status, String note, long failuresLastHour) {
    }

    public record Transcription(String status, String note, boolean configured, long failuresLastHour) {
    }

    public record Errors(long count24h, java.util.List<ServerErrorTracker.PathCount> topPaths) {
    }

    public record SystemStatus(
            Instant checkedAt, Check api, Database database, Email email, Rates rates, Ai ai,
            Transcription transcription, Errors errors) {
    }

    private static final long SLOW_DB_MS = 500;

    private final InstallStatusService installStatusService;
    private final EmailSender emailSender;
    private final FxService fxService;
    private final TranscribeService transcribeService;
    private final ServerErrorTracker errorTracker;
    private final JdbcClient jdbc;
    private final FinLogProperties properties;

    public SystemStatus check() {
        boolean dbUp = true;
        Database database;
        try {
            long started = System.nanoTime();
            InstallStatusResponse install = installStatusService.checkInstall();
            long ms = (System.nanoTime() - started) / 1_000_000;
            if (!install.databaseConnected()) {
                dbUp = false;
                database = new Database("down", "The database isn't answering", null, null);
            } else {
                database = new Database(
                        ms > SLOW_DB_MS ? "slow" : "ok", "Answered in " + ms + " ms",
                        install.migrationsApplied(), install.migrationsPending());
            }
        } catch (RuntimeException e) {
            log.warn("Status: database check failed: {}", e.getMessage());
            dbUp = false;
            database = new Database("down", "The database isn't answering", null, null);
        }

        long[] ai = dbUp ? failures("feature in ('log', 'advice')") : new long[] {0, 0};
        long[] speech = dbUp ? failures("feature = 'transcribe'") : new long[] {0, 0};
        return new SystemStatus(
                Instant.now(), api(), database, email(), rates(), ai(ai, dbUp), transcription(speech, dbUp),
                errors());
    }

    private Check api() {
        long seconds = ManagementFactory.getRuntimeMXBean().getUptime() / 1000;
        return new Check("ok", "Up for " + duration(Duration.ofSeconds(seconds)));
    }

    private Email email() {
        try {
            Instant last = emailSender.lastSentAt();
            long failed = emailSender.failuresSince(Instant.now().minus(Duration.ofHours(24)));
            if (!emailSender.isConfigured()) {
                return new Email("ok", "No email provider is set, so emails are only written to the log", last, failed);
            }
            String status = failed == 0 ? "ok" : (last != null && emailSender.failuresSince(last) == 0 ? "slow" : "down");
            String note = failed == 0
                    ? (last == null ? "Nothing sent since the API started" : "Last sent " + ago(last))
                    : failed + " failed in the last 24 hours";
            return new Email(status, note, last, failed);
        } catch (RuntimeException e) {
            return new Email("down", "Couldn't check email", null, 0);
        }
    }

    private Rates rates() {
        try {
            FxService.Status status = fxService.status();
            if (status == null || status.lastFetchedAt() == null) {
                return new Rates("ok", "No rates fetched since the API started", null, false);
            }
            if (status.servingCached()) {
                return new Rates("slow", "The provider isn't answering; serving older rates, last fetched "
                        + ago(status.lastFetchedAt()), status.lastFetchedAt(), true);
            }
            return new Rates("ok", "Last fetched " + ago(status.lastFetchedAt()), status.lastFetchedAt(), false);
        } catch (RuntimeException e) {
            return new Rates("down", "Couldn't check rates", null, false);
        }
    }

    private Ai ai(long[] counts, boolean dbUp) {
        if (!dbUp) {
            return new Ai("down", "Can't read AI calls while the database is down", 0);
        }
        boolean configured = properties.ai() != null && properties.ai().anthropic() != null
                && properties.ai().anthropic().apiKey() != null && !properties.ai().anthropic().apiKey().isBlank();
        if (!configured) {
            return new Ai("down", "No AI key is set (ANTHROPIC_API_KEY)", counts[1]);
        }
        return new Ai(health(counts), summary(counts), counts[1]);
    }

    private Transcription transcription(long[] counts, boolean dbUp) {
        boolean configured = transcribeService.isConfigured();
        if (!configured) {
            return new Transcription("down", "Voice input is off (no transcription key)", false, counts[1]);
        }
        if (!dbUp) {
            return new Transcription("down", "Can't read calls while the database is down", true, 0);
        }
        return new Transcription(health(counts), summary(counts), true, counts[1]);
    }

    private Errors errors() {
        ServerErrorTracker.Summary summary = errorTracker.last24Hours();
        return new Errors(summary.count(), summary.topPaths());
    }

    /** {calls, failures} in the last hour. */
    private long[] failures(String featureCondition) {
        try {
            return jdbc.sql("select count(*) as calls, count(*) filter (where not success) as failed from ai_calls"
                            + " where at > now() - interval '1 hour' and " + featureCondition)
                    .query((rs, n) -> new long[] {rs.getLong("calls"), rs.getLong("failed")})
                    .single();
        } catch (RuntimeException e) {
            return new long[] {0, 0};
        }
    }

    private static String health(long[] counts) {
        if (counts[1] == 0) {
            return "ok";
        }
        return counts[0] >= 3 && counts[1] * 2 >= counts[0] ? "down" : "slow";
    }

    private static String summary(long[] counts) {
        return counts[0] == 0
                ? "No calls in the last hour"
                : counts[1] + " of " + counts[0] + " calls failed in the last hour";
    }

    private static String ago(Instant at) {
        return duration(Duration.between(at, Instant.now())) + " ago";
    }

    private static String duration(Duration d) {
        long minutes = Math.max(0, d.toMinutes());
        if (minutes < 1) {
            return "less than a minute";
        }
        if (minutes < 60) {
            return minutes + (minutes == 1 ? " minute" : " minutes");
        }
        long hours = minutes / 60;
        if (hours < 48) {
            return hours + (hours == 1 ? " hour" : " hours");
        }
        return hours / 24 + " days";
    }
}
