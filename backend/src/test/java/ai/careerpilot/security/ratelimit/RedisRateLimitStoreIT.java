package ai.careerpilot.security.ratelimit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * OPT-IN real-Redis test of the Lua script (TTL on first hit, count, limit, window expiry).
 * Skipped unless RATELIMIT_TEST_REDIS_HOST is set, so it never breaks the offline suite.
 * <pre>
 *   docker run --rm -p 6379:6379 redis:7-alpine
 *   RATELIMIT_TEST_REDIS_HOST=localhost mvn -B test -Dtest=RedisRateLimitStoreIT
 *   (optional: RATELIMIT_TEST_REDIS_PORT, RATELIMIT_TEST_REDIS_PASSWORD)
 * </pre>
 * NOT executed by the author (Docker was unavailable in the authoring environment).
 */
class RedisRateLimitStoreIT {

    private LettuceConnectionFactory factory;
    private StringRedisTemplate template;
    private final String prefix = "rl:it:" + UUID.randomUUID() + ":";

    @BeforeEach
    void connect() {
        String host = System.getenv("RATELIMIT_TEST_REDIS_HOST");
        assumeTrue(host != null && !host.isBlank(), "RATELIMIT_TEST_REDIS_HOST not set - skipping real-Redis test");
        String port = System.getenv().getOrDefault("RATELIMIT_TEST_REDIS_PORT", "6379");
        RedisStandaloneConfiguration cfg = new RedisStandaloneConfiguration(host, Integer.parseInt(port));
        String pw = System.getenv("RATELIMIT_TEST_REDIS_PASSWORD");
        if (pw != null && !pw.isBlank()) {
            cfg.setPassword(pw);
        }
        factory = new LettuceConnectionFactory(cfg);
        factory.afterPropertiesSet();
        template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
    }

    @AfterEach
    void cleanup() {
        if (template != null) {
            var keys = template.keys(prefix + "*");
            if (keys != null && !keys.isEmpty()) {
                template.delete(keys);
            }
        }
        if (factory != null) {
            factory.destroy();
        }
    }

    @Test
    void countsLimitsAndExpires() throws Exception {
        RedisRateLimitStore store = new RedisRateLimitStore(template);
        String key = prefix + "k";
        assertThat(store.hit(key, 2, 1500).allowed()).isTrue();
        assertThat(store.hit(key, 2, 1500).allowed()).isTrue();
        RateLimitStore.Decision denied = store.hit(key, 2, 1500);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterMillis()).isBetween(1L, 1500L);
        assertThat(template.getExpire(key, java.util.concurrent.TimeUnit.MILLISECONDS)).isPositive();
        Thread.sleep(1700);
        assertThat(store.hit(key, 2, 1500).allowed()).isTrue(); // window expired -> counter reset
    }
}
