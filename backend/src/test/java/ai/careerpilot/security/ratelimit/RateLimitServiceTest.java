package ai.careerpilot.security.ratelimit;

import ai.careerpilot.security.ratelimit.RateLimitProperties.Policy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitServiceTest {

    private final AtomicLong now = new AtomicLong(5_000_000);
    private RateLimitProperties props;
    private FakeRedisStore redis;
    private LocalRateLimitStore local;
    private RateLimitService svc;

    @BeforeEach
    void setUp() {
        props = new RateLimitProperties();
        props.setRedisBackoffSeconds(10);
        redis = new FakeRedisStore(now::get);
        local = new LocalRateLimitStore(1000, now::get);
        svc = new RateLimitService(props, redis, local, now::get);
    }

    @Test
    void allowsUpToBurstThenRejectsWithRetryAfter() {
        props.setLogin(new Policy(5, 60, 0, 0));
        for (int i = 0; i < 5; i++) {
            assertThat(svc.check(RateLimitClass.LOGIN_IP, "1.1.1.1").allowed()).isTrue();
        }
        now.addAndGet(20_000);
        RateLimitService.Result r = svc.check(RateLimitClass.LOGIN_IP, "1.1.1.1");
        assertThat(r.allowed()).isFalse();
        assertThat(r.unavailable()).isFalse();
        assertThat(r.retryAfterSeconds()).isEqualTo(40);
    }

    @Test
    void windowResetAllowsAgain() {
        props.setLogin(new Policy(1, 60, 0, 0));
        svc.check(RateLimitClass.LOGIN_IP, "ip");
        assertThat(svc.check(RateLimitClass.LOGIN_IP, "ip").allowed()).isFalse();
        now.addAndGet(60_000);
        assertThat(svc.check(RateLimitClass.LOGIN_IP, "ip").allowed()).isTrue();
    }

    @Test
    void sustainedWindowBlocksEvenWhenBurstWindowResets() {
        props.setAi(new Policy(2, 60, 3, 3600));
        assertThat(svc.check(RateLimitClass.AI, "u").allowed()).isTrue();
        assertThat(svc.check(RateLimitClass.AI, "u").allowed()).isTrue();
        now.addAndGet(61_000); // burst window reset
        assertThat(svc.check(RateLimitClass.AI, "u").allowed()).isTrue(); // 3rd sustained
        now.addAndGet(61_000);
        RateLimitService.Result r = svc.check(RateLimitClass.AI, "u"); // 4th sustained
        assertThat(r.allowed()).isFalse();
        assertThat(r.retryAfterSeconds()).isGreaterThan(60);
    }

    @Test
    void classesHaveIndependentThresholdsAndCounters() {
        props.setLogin(new Policy(1, 60, 0, 0));
        props.setRegister(new Policy(3, 60, 0, 0));
        svc.check(RateLimitClass.LOGIN_IP, "ip");
        assertThat(svc.check(RateLimitClass.LOGIN_IP, "ip").allowed()).isFalse();
        for (int i = 0; i < 3; i++) {
            assertThat(svc.check(RateLimitClass.REGISTER, "ip").allowed()).isTrue();
        }
        assertThat(svc.check(RateLimitClass.REGISTER, "ip").allowed()).isFalse();
    }

    @Test
    void differentSubjectsAreIndependent() {
        props.setAi(new Policy(1, 60, 0, 0));
        assertThat(svc.check(RateLimitClass.AI, "userA").allowed()).isTrue();
        assertThat(svc.check(RateLimitClass.AI, "userA").allowed()).isFalse();
        assertThat(svc.check(RateLimitClass.AI, "userB").allowed()).isTrue();
    }

    @Test
    void rejectedBurstHitDoesNotConsumeSustainedBudget() {
        props.setAi(new Policy(1, 60, 2, 3600));
        svc.check(RateLimitClass.AI, "u");
        for (int i = 0; i < 10; i++) {
            svc.check(RateLimitClass.AI, "u"); // all rejected by burst
        }
        now.addAndGet(61_000);
        assertThat(svc.check(RateLimitClass.AI, "u").allowed()).isTrue(); // sustained count is 2, still within 2
    }

    // ---- Redis failure policy ----

    @Test
    void redisDownOnAuthPathFallsBackToStrictLocalLimitNotUnlimited() {
        redis.down = true;
        props.setLogin(new Policy(3, 60, 0, 0));
        for (int i = 0; i < 3; i++) {
            assertThat(svc.check(RateLimitClass.LOGIN_IP, "ip").allowed()).isTrue();
        }
        RateLimitService.Result r = svc.check(RateLimitClass.LOGIN_IP, "ip");
        assertThat(r.allowed()).isFalse();
        assertThat(r.unavailable()).isFalse(); // a normal 429, enforced locally
    }

    @Test
    void redisDownOnGeneralApiStillEnforcesLocalLimit() {
        redis.down = true;
        props.setGeneralUser(new Policy(2, 60, 0, 0));
        assertThat(svc.check(RateLimitClass.GENERAL_USER, "u").allowed()).isTrue();
        assertThat(svc.check(RateLimitClass.GENERAL_USER, "u").allowed()).isTrue();
        assertThat(svc.check(RateLimitClass.GENERAL_USER, "u").allowed()).isFalse();
    }

    @Test
    void redisIsSkippedDuringBackoffAndRetriedAfterwards() {
        redis.down = true;
        svc.check(RateLimitClass.GENERAL_IP, "ip");
        int callsAfterFirstFailure = redis.calls.get();
        svc.check(RateLimitClass.GENERAL_IP, "ip");
        svc.check(RateLimitClass.GENERAL_IP, "ip");
        assertThat(redis.calls.get()).isEqualTo(callsAfterFirstFailure); // not hammered
        redis.down = false;
        now.addAndGet(11_000);
        svc.check(RateLimitClass.GENERAL_IP, "ip");
        assertThat(redis.calls.get()).isGreaterThan(callsAfterFirstFailure); // recovered
    }

    @Test
    void localStoreExhaustedFailsClosedOnAuthWith503() {
        redis.down = true;
        RateLimitService tiny = new RateLimitService(props, redis, new LocalRateLimitStore(1, now::get), now::get);
        tiny.check(RateLimitClass.LOGIN_IP, "ip1"); // occupies the only slot
        RateLimitService.Result r = tiny.check(RateLimitClass.LOGIN_IP, "ip2");
        assertThat(r.allowed()).isFalse();
        assertThat(r.unavailable()).isTrue();
        assertThat(r.retryAfterSeconds()).isPositive();
    }

    @Test
    void localStoreExhaustedFailsOpenOnGeneralApi() {
        redis.down = true;
        RateLimitService tiny = new RateLimitService(props, redis, new LocalRateLimitStore(1, now::get), now::get);
        tiny.check(RateLimitClass.GENERAL_USER, "u1");
        assertThat(tiny.check(RateLimitClass.GENERAL_USER, "u2").allowed()).isTrue();
    }

    @Test
    void noRedisBeanBehavesLikeRedisDown() {
        RateLimitService noRedis = new RateLimitService(props, null, local, now::get);
        props.setLogin(new Policy(1, 60, 0, 0));
        assertThat(noRedis.check(RateLimitClass.LOGIN_IP, "ip").allowed()).isTrue();
        assertThat(noRedis.check(RateLimitClass.LOGIN_IP, "ip").allowed()).isFalse();
    }

    @Test
    void sensitiveClassification() {
        assertThat(RateLimitClass.LOGIN_IP.sensitive()).isTrue();
        assertThat(RateLimitClass.LOGIN_ACCOUNT.sensitive()).isTrue();
        assertThat(RateLimitClass.REGISTER.sensitive()).isTrue();
        assertThat(RateLimitClass.REFRESH.sensitive()).isTrue();
        assertThat(RateLimitClass.AUTH_OTHER.sensitive()).isTrue();
        assertThat(RateLimitClass.AI.sensitive()).isFalse();
        assertThat(RateLimitClass.GENERAL_USER.sensitive()).isFalse();
        assertThat(RateLimitClass.GENERAL_IP.sensitive()).isFalse();
    }
}
