package com.finlog.mcp;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Fixed-window counters held in memory (addresses and ids are never stored). */
@Component
public class McpRateLimiter {

    private static final class Window {
        long startedAt;
        int used;
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    /** Counts one call. Returns 0 when allowed, else the seconds until the window resets. */
    public long tryAcquire(String key, int limit, Duration window) {
        return tryAcquire(key, limit, window, System.currentTimeMillis());
    }

    long tryAcquire(String key, int limit, Duration window, long nowMs) {
        long windowMs = window.toMillis();
        if (windows.size() > 20_000) {
            windows.values().removeIf(w -> nowMs - w.startedAt >= 3_600_000L);
        }
        Window w = windows.computeIfAbsent(key, k -> new Window());
        synchronized (w) {
            if (nowMs - w.startedAt >= windowMs) {
                w.startedAt = nowMs;
                w.used = 0;
            }
            if (w.used >= limit) {
                return Math.max(1, (w.startedAt + windowMs - nowMs + 999) / 1000);
            }
            w.used++;
            return 0;
        }
    }
}
