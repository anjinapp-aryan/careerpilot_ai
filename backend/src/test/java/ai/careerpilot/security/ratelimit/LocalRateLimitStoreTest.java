package ai.careerpilot.security.ratelimit;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalRateLimitStoreTest {

    private final AtomicLong now = new AtomicLong(1_000_000);

    @Test
    void allowsUpToLimitThenBlocksAndReportsRetryAfter() {
        LocalRateLimitStore s = new LocalRateLimitStore(100, now::get);
        for (int i = 0; i < 3; i++) {
            assertThat(s.hit("k", 3, 60_000).allowed()).isTrue();
        }
        now.addAndGet(10_000);
        RateLimitStore.Decision d = s.hit("k", 3, 60_000);
        assertThat(d.allowed()).isFalse();
        assertThat(d.retryAfterMillis()).isEqualTo(50_000);
    }

    @Test
    void windowResetsAfterExpiry() {
        LocalRateLimitStore s = new LocalRateLimitStore(100, now::get);
        s.hit("k", 1, 60_000);
        assertThat(s.hit("k", 1, 60_000).allowed()).isFalse();
        now.addAndGet(60_000);
        assertThat(s.hit("k", 1, 60_000).allowed()).isTrue();
    }

    @Test
    void keysAreIndependent() {
        LocalRateLimitStore s = new LocalRateLimitStore(100, now::get);
        s.hit("a", 1, 60_000);
        assertThat(s.hit("a", 1, 60_000).allowed()).isFalse();
        assertThat(s.hit("b", 1, 60_000).allowed()).isTrue();
    }

    @Test
    void fullTableOfLiveWindowsRefusesNewKeysInsteadOfGrowing() {
        LocalRateLimitStore s = new LocalRateLimitStore(2, now::get);
        s.hit("a", 5, 60_000);
        s.hit("b", 5, 60_000);
        assertThatThrownBy(() -> s.hit("c", 5, 60_000)).isInstanceOf(RateLimitStoreException.class);
        assertThat(s.size()).isEqualTo(2);
        assertThat(s.hit("a", 5, 60_000).allowed()).isTrue(); // existing keys still served
        now.addAndGet(60_000); // expiry frees room
        assertThat(s.hit("c", 5, 60_000).allowed()).isTrue();
    }
}
