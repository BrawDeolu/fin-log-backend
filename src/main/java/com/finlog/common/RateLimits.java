package com.finlog.common;

import com.finlog.mcp.McpRateLimiter;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Limits on sign-in attempts and AI calls. Held in memory, so they are per instance. */
@Component
@RequiredArgsConstructor
public class RateLimits {

    private static final Duration MINUTE = Duration.ofMinutes(1);
    private static final Duration QUARTER_HOUR = Duration.ofMinutes(15);
    private static final Duration HOUR = Duration.ofHours(1);

    static final int SIGN_INS_PER_ADDRESS = 50;
    static final int SIGN_INS_PER_ACCOUNT = 10;

    /** Calls one person may make, shared by the app and connected assistants. */
    public enum Ai {
        LOG(20, 120),
        ADVICE(5, 30),
        TRANSCRIBE(10, 60);

        final int perMinute;
        final int perHour;

        Ai(int perMinute, int perHour) {
            this.perMinute = perMinute;
            this.perHour = perHour;
        }
    }

    private final McpRateLimiter limiter;

    /** Counts one password or emailed-code attempt, by caller address and by the account being tried. */
    public void checkSignIn(String address, String email) {
        check("signin-address:" + address, SIGN_INS_PER_ADDRESS, QUARTER_HOUR);
        check("signin-account:" + email.trim().toLowerCase(Locale.ROOT), SIGN_INS_PER_ACCOUNT, QUARTER_HOUR);
    }

    public void checkAi(UUID userId, Ai feature) {
        check("ai-minute:" + feature + ":" + userId, feature.perMinute, MINUTE);
        check("ai-hour:" + feature + ":" + userId, feature.perHour, HOUR);
    }

    private void check(String key, int limit, Duration window) {
        long wait = limiter.tryAcquire(key, limit, window);
        if (wait > 0) {
            throw new TooManyRequestsException(wait);
        }
    }
}
