package in.truerenewables.pgcontrol.security;

import in.truerenewables.pgcontrol.common.ApiException;
import jakarta.annotation.PreDestroy;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.concurrent.*;

/**
 * BCrypt is deliberately CPU-heavy. Running it directly on request threads causes two
 * problems found in stress testing:
 *  1. with virtual threads, a few hashes occupy every carrier thread and stall all
 *     other requests (virtual threads are not pre-empted while computing);
 *  2. hashing inside a DB transaction holds a pool connection for the whole hash.
 * So hashing runs on a small fixed pool of platform threads, outside any transaction,
 * with a bounded queue: when the queue is full callers get 503 quickly instead of
 * timing out.
 */
@Component
public class PinHasher {
    private final PasswordEncoder encoder;
    private final ThreadPoolExecutor pool;

    public PinHasher(PasswordEncoder encoder) {
        this.encoder = encoder;
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors());
        this.pool = new ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(threads * 64),
                r -> { Thread t = new Thread(r, "pin-hasher"); t.setDaemon(true); return t; },
                new ThreadPoolExecutor.AbortPolicy());
    }

    public boolean matches(String pin, String hash) { return run(() -> encoder.matches(pin == null ? "" : pin, hash)); }

    public String hash(String pin) { return run(() -> encoder.encode(pin)); }

    private <T> T run(Callable<T> task) {
        Future<T> f;
        try {
            f = pool.submit(task);
        } catch (RejectedExecutionException e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "BUSY", "Too many logins right now. Please try again in a moment.");
        }
        try {
            return f.get(10, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            f.cancel(true);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "BUSY", "Too many logins right now. Please try again in a moment.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    @PreDestroy
    void shutdown() { pool.shutdownNow(); }
}
