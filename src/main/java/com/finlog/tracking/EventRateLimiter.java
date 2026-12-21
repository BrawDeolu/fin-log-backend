package com.finlog.tracking;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** At most {@value #LIMIT} events a minute per address. Held in memory only; addresses are never stored. */
@Component
public class EventRateLimiter {

    static final int LIMIT = 120;
    private static final long WINDOW_MS = Duration.ofMinutes(1).toMillis();

    private static final class Window {
        long startedAt;
        int used;
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    /** True when {@code events} more events fit in this address's current minute (and counts them). */
    public boolean tryAcquire(String address, int events) {
        return tryAcquire(address, events, System.currentTimeMillis());
    }

    boolean tryAcquire(String address, int events, long nowMs) {
        if (windows.size() > 10_000) {
            windows.values().removeIf(w -> nowMs - w.startedAt >= WINDOW_MS);
        }
        Window window = windows.computeIfAbsent(address, a -> new Window());
        synchronized (window) {
            if (nowMs - window.startedAt >= WINDOW_MS) {
                window.startedAt = nowMs;
                window.used = 0;
            }
            if (window.used + events > LIMIT) {
                return false;
            }
            window.used += events;
            return true;
        }
    }
}
