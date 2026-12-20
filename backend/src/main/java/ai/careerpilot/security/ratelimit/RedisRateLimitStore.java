package ai.careerpilot.security.ratelimit;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

/**
 * Shared fixed-window counter on Redis. One atomic Lua call per hit (INCR + PEXPIRE on first hit,
 * self-healing if a key ever lost its TTL). No new dependency: uses the existing
 * spring-boot-starter-data-redis {@link StringRedisTemplate}. Keys are namespaced {@code rl:} and
 * always carry a TTL, so they cannot accumulate.
 */
public class RedisRateLimitStore implements RateLimitStore {

    static final String SCRIPT = """
            local c = redis.call('INCR', KEYS[1])
            if c == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            local t = redis.call('PTTL', KEYS[1])
            if t < 0 then redis.call('PEXPIRE', KEYS[1], ARGV[1]); t = tonumber(ARGV[1]) end
            return {c, t}
            """;

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static final RedisScript<List> LUA = new DefaultRedisScript<>(SCRIPT, List.class);

    private final StringRedisTemplate redis;

    public RedisRateLimitStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Decision hit(String key, int limit, long windowMillis) {
        try {
            List<Object> r = (List<Object>) redis.execute(LUA, List.of(key), Long.toString(windowMillis));
            if (r == null || r.size() < 2) {
                throw new RateLimitStoreException("empty redis rate-limit reply");
            }
            long count = ((Number) r.get(0)).longValue();
            long ttl = ((Number) r.get(1)).longValue();
            return new Decision(count <= limit, count, Math.max(1, ttl));
        } catch (RateLimitStoreException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new RateLimitStoreException("redis rate-limit call failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
