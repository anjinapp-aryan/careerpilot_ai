package ai.careerpilot.security.ratelimit;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/** Stand-in for Redis: real fixed-window semantics (shared Local impl) plus a switchable outage. */
class FakeRedisStore implements RateLimitStore {
    final LocalRateLimitStore delegate;
    volatile boolean down;
    final AtomicInteger calls = new AtomicInteger();

    FakeRedisStore(LongSupplier clock) {
        this.delegate = new LocalRateLimitStore(10_000, clock);
    }

    @Override
    public Decision hit(String key, int limit, long windowMillis) {
        calls.incrementAndGet();
        if (down) {
            throw new RateLimitStoreException("simulated redis outage");
        }
        return delegate.hit(key, limit, windowMillis);
    }
}
