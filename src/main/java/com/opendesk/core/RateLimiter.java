package com.opendesk.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple fixed-window rate limit: at most N requests per key (for example an IP address) per window.
 * Stops one person from flooding the AI (each message costs CPU time) or brute-forcing verification.
 */
public class RateLimiter {

    private record Window(Instant start, int count) {}

    private final int limit;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public RateLimiter(int limit, Duration window, Clock clock) {
        this.limit = limit;
        this.window = window;
        this.clock = clock;
    }

    /** @return true if this request is allowed, false if the key is over its limit */
    public boolean allow(String key) {
        Instant now = clock.instant();
        Window w = windows.compute(key, (k, old) ->
            old == null || now.isAfter(old.start().plus(window)) ? new Window(now, 1) : new Window(old.start(), old.count() + 1));
        if (windows.size() > 10_000) windows.entrySet().removeIf(e -> now.isAfter(e.getValue().start().plus(window)));
        return w.count() <= limit;
    }
}
