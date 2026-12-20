package ai.careerpilot.security.ratelimit;

/**
 * Minimal counter store behind the rate limiter. One call = one request against one fixed window.
 * Implementations: {@link RedisRateLimitStore} (shared, authoritative) and {@link LocalRateLimitStore}
 * (per-JVM fallback used when Redis is unavailable).
 */
public interface RateLimitStore {

    /**
     * Atomically counts one hit against {@code key} in a fixed window of {@code windowMillis} and
     * reports whether it is within {@code limit}.
     *
     * @throws RateLimitStoreException if the backing store cannot answer (callers decide fail policy)
     */
    Decision hit(String key, int limit, long windowMillis);

    /** @param count hits in the current window including this one; @param retryAfterMillis time until the window resets. */
    record Decision(boolean allowed, long count, long retryAfterMillis) {}
}
