package ai.careerpilot.security.ratelimit;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Mocked-template tests only: no real Redis was available (no Docker). The Lua script itself is exercised by
 * the opt-in integration test described in RATE_LIMITING_CONFIGURATION.md.
 */
class RedisRateLimitStoreTest {

    @SuppressWarnings({"unchecked", "rawtypes"})
    private StringRedisTemplate templateReturning(Object reply) {
        StringRedisTemplate t = mock(StringRedisTemplate.class);
        when(t.execute(any(RedisScript.class), anyList(), eq("60000"))).thenReturn(reply);
        return t;
    }

    @Test
    void withinLimitIsAllowed() {
        RedisRateLimitStore s = new RedisRateLimitStore(templateReturning(List.of(3L, 42_000L)));
        RateLimitStore.Decision d = s.hit("rl:x", 5, 60_000);
        assertThat(d.allowed()).isTrue();
        assertThat(d.count()).isEqualTo(3);
        assertThat(d.retryAfterMillis()).isEqualTo(42_000);
    }

    @Test
    void overLimitIsDenied() {
        RedisRateLimitStore s = new RedisRateLimitStore(templateReturning(List.of(6L, 10_000L)));
        assertThat(s.hit("rl:x", 5, 60_000).allowed()).isFalse();
    }

    @Test
    void connectionFailureBecomesStoreException() {
        StringRedisTemplate t = mock(StringRedisTemplate.class);
        when(t.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new RedisConnectionFailureException("boom secret-host"));
        RedisRateLimitStore s = new RedisRateLimitStore(t);
        assertThatThrownBy(() -> s.hit("rl:x", 5, 60_000))
                .isInstanceOf(RateLimitStoreException.class)
                .hasMessageNotContaining("secret-host"); // no connection details leaked into the message
    }

    @Test
    void nullReplyIsAStoreFailureNotAnAllow() {
        RedisRateLimitStore s = new RedisRateLimitStore(templateReturning(null));
        assertThatThrownBy(() -> s.hit("rl:x", 5, 60_000)).isInstanceOf(RateLimitStoreException.class);
    }

    @Test
    void scriptSetsTtlOnFirstHit() {
        assertThat(RedisRateLimitStore.SCRIPT).contains("INCR").contains("PEXPIRE");
    }
}
