package in.truerenewables.pgcontrol.security;

import in.truerenewables.pgcontrol.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-IP fixed-window limiter for unauthenticated endpoints (login, magic links).
 * Single-instance; behind several instances use the reverse proxy limit as well
 * (see deploy/nginx.conf).
 */
@Component
public class LoginRateLimiter {
    private final int limitPerMinute;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public LoginRateLimiter(@org.springframework.beans.factory.annotation.Value("${app.auth-rate-limit-per-minute:20}") int limitPerMinute) {
        this.limitPerMinute = limitPerMinute;
    }

    private static final class Window {
        final long minute;
        final AtomicInteger count = new AtomicInteger();
        Window(long minute) { this.minute = minute; }
    }

    public void check(String ip) {
        long minute = System.currentTimeMillis() / 60_000;
        Window w = windows.compute(ip, (k, old) -> old == null || old.minute != minute ? new Window(minute) : old);
        if (w.count.incrementAndGet() > limitPerMinute) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many attempts. Wait a minute and try again.");
        }
        if (windows.size() > 100_000) windows.clear();
    }
}
