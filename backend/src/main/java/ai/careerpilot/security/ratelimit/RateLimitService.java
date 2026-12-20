package ai.careerpilot.security.ratelimit;

import ai.careerpilot.security.ratelimit.RateLimitProperties.Policy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Applies per-class policies against a shared store with an explicit failure policy:
 * <ul>
 *   <li>Redis healthy: Redis counters are authoritative (shared across instances/restarts).</li>
 *   <li>Redis failing: Redis is skipped for {@code redis-backoff-seconds} (so a dead Redis does not
 *       add a timeout to every request) and a bounded per-JVM {@link LocalRateLimitStore} enforces the
 *       <b>same</b> limits. Nothing is ever unlimited.</li>
 *   <li>If even the local store cannot answer (key table full): <b>sensitive</b> (auth) classes
 *       are rejected with 503 + Retry-After (fail closed); other classes are allowed (fail open),
 *       with a loud, throttled log line.</li>
 * </ul>
 */
@Service
public class RateLimitService {

    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);
    private static final long LOG_INTERVAL_MS = 30_000;

    private final RateLimitProperties props;
    private final RateLimitStore redisStore; // null when no Redis bean is present
    private final RateLimitStore localStore;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Long> lastLog = new ConcurrentHashMap<>();
    private volatile long redisDownUntil = 0;

    @Autowired
    public RateLimitService(RateLimitProperties props, ObjectProvider<StringRedisTemplate> redis) {
        this(props,
                redis.getIfAvailable() == null ? null : new RedisRateLimitStore(redis.getIfAvailable()),
                new LocalRateLimitStore(props.getLocalFallbackMaxKeys()),
                System::currentTimeMillis);
    }

    public RateLimitService(RateLimitProperties props, RateLimitStore redisStore,
                            RateLimitStore localStore, LongSupplier clock) {
        this.props = props;
        this.redisStore = redisStore;
        this.localStore = localStore;
        this.clock = clock;
        if (redisStore == null) {
            log.warn("RateLimit: no Redis available - using strict local in-memory limiter only");
        }
    }

    public boolean isEnabled() {
        return props.isEnabled();
    }

    /** Outcome of one check. {@code unavailable} means rejected because enforcement itself failed (503). */
    public record Result(boolean allowed, boolean unavailable, long retryAfterSeconds) {
        static final Result ALLOWED = new Result(true, false, 0);
    }

    public Result check(RateLimitClass cls, String subject) {
        Policy p = props.policyFor(cls);
        try {
            Result burst = hitWindow(cls, "b", subject, p.getBurst(), p.getBurstWindowSeconds());
            if (!burst.allowed()) {
                return burst;
            }
            if (p.getSustained() > 0 && p.getSustainedWindowSeconds() > 0) {
                return hitWindow(cls, "s", subject, p.getSustained(), p.getSustainedWindowSeconds());
            }
            return Result.ALLOWED;
        } catch (RateLimitStoreException e) {
            if (cls.sensitive()) {
                throttledLog(cls.key() + ":closed", "RateLimit: enforcement unavailable for sensitive class "
                        + cls.key() + " - rejecting (fail closed): " + e.getMessage());
                return new Result(false, true, props.getRedisBackoffSeconds());
            }
            throttledLog(cls.key() + ":open", "RateLimit: enforcement unavailable for class "
                    + cls.key() + " - allowing (fail open): " + e.getMessage());
            return Result.ALLOWED;
        }
    }

    private Result hitWindow(RateLimitClass cls, String tier, String subject, int limit, int windowSeconds) {
        String key = "rl:" + cls.key() + ":" + tier + ":" + subject;
        long windowMs = windowSeconds * 1000L;
        RateLimitStore.Decision d = null;
        if (redisStore != null && clock.getAsLong() >= redisDownUntil) {
            try {
                d = redisStore.hit(key, limit, windowMs);
            } catch (RateLimitStoreException e) {
                redisDownUntil = clock.getAsLong() + props.getRedisBackoffSeconds() * 1000L;
                throttledLog("redis-down", "RateLimit: Redis unavailable (" + e.getMessage()
                        + ") - degrading to local limiter for " + props.getRedisBackoffSeconds() + "s");
            }
        }
        if (d == null) {
            d = localStore.hit(key, limit, windowMs); // may throw -> handled in check()
        }
        if (d.allowed()) {
            return Result.ALLOWED;
        }
        return new Result(false, false, Math.max(1, (d.retryAfterMillis() + 999) / 1000));
    }

    private void throttledLog(String k, String msg) {
        long now = clock.getAsLong();
        Long prev = lastLog.get(k);
        if (prev == null || now - prev >= LOG_INTERVAL_MS) {
            lastLog.put(k, now);
            log.error(msg);
        }
    }
}
