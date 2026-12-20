package ai.careerpilot.security.ratelimit;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * In-memory fixed-window store. Used only as the fallback when Redis is down. Bounded: when the
 * key table is full of live windows it throws {@link RateLimitStoreException} rather than growing,
 * so a key-flood while degraded can never exhaust the heap (the service then applies the
 * fail-closed/fail-open policy for that request class).
 */
public class LocalRateLimitStore implements RateLimitStore {

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final int maxKeys;
    private final LongSupplier clock;

    public LocalRateLimitStore(int maxKeys) {
        this(maxKeys, System::currentTimeMillis);
    }

    public LocalRateLimitStore(int maxKeys, LongSupplier clock) {
        this.maxKeys = maxKeys;
        this.clock = clock;
    }

    @Override
    public Decision hit(String key, int limit, long windowMillis) {
        long now = clock.getAsLong();
        if (windows.size() >= maxKeys && !windows.containsKey(key)) {
            purgeExpired(now);
            if (windows.size() >= maxKeys) {
                throw new RateLimitStoreException("local rate-limit table full");
            }
        }
        Window w = windows.computeIfAbsent(key, k -> new Window(now + windowMillis));
        synchronized (w) {
            if (now >= w.resetAt) {
                w.resetAt = now + windowMillis;
                w.count = 0;
            }
            w.count++;
            return new Decision(w.count <= limit, w.count, Math.max(1, w.resetAt - now));
        }
    }

    int size() {
        return windows.size();
    }

    private void purgeExpired(long now) {
        windows.entrySet().removeIf(e -> {
            Window w = e.getValue();
            synchronized (w) {
                return now >= w.resetAt;
            }
        });
    }

    private static final class Window {
        long resetAt;
        long count;

        Window(long resetAt) {
            this.resetAt = resetAt;
        }
    }
}
