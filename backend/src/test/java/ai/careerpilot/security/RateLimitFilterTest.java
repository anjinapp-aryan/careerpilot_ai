package ai.careerpilot.security;

import ai.careerpilot.security.ratelimit.ClientIpResolver;
import ai.careerpilot.security.ratelimit.LocalRateLimitStore;
import ai.careerpilot.security.ratelimit.RateLimitProperties;
import ai.careerpilot.security.ratelimit.RateLimitProperties.Policy;
import ai.careerpilot.security.ratelimit.RateLimitService;
import ai.careerpilot.security.ratelimit.RateLimitStore;
import ai.careerpilot.security.ratelimit.RateLimitStoreException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Filter-level behaviour with a fake (in-memory) store standing in for Redis. NOT a real-Redis test: see
 * docs/android-readiness-audit/RATE_LIMITING_CONFIGURATION.md for the opt-in integration command.
 */
class RateLimitFilterTest {

    private final AtomicLong now = new AtomicLong(9_000_000);
    private RateLimitProperties props;
    private SwitchableStore redis;
    private RateLimitFilter filter;

    /** Real fixed-window semantics, switchable outage. */
    static final class SwitchableStore implements RateLimitStore {
        final LocalRateLimitStore d;
        volatile boolean down;

        SwitchableStore(AtomicLong clock) {
            d = new LocalRateLimitStore(10_000, clock::get);
        }

        @Override
        public Decision hit(String key, int limit, long windowMillis) {
            if (down) {
                throw new RateLimitStoreException("down");
            }
            return d.hit(key, limit, windowMillis);
        }
    }

    @BeforeEach
    void setUp() {
        props = new RateLimitProperties();
        props.setEnabled(true);
        redis = new SwitchableStore(now);
        build();
    }

    private void build() {
        RateLimitService svc = new RateLimitService(props, redis, new LocalRateLimitStore(1000, now::get), now::get);
        filter = new RateLimitFilter(svc, new ClientIpResolver(props.getTrustedProxies()));
    }

    private static MockHttpServletRequest req(String method, String path, String remote) {
        MockHttpServletRequest r = new MockHttpServletRequest(method, path);
        r.setRemoteAddr(remote);
        return r;
    }

    private static MockHttpServletRequest login(String remote, String email) {
        MockHttpServletRequest r = req("POST", "/api/auth/login", remote);
        r.setContentType("application/json");
        r.setContent(("{\"email\":\"" + email + "\",\"password\":\"x\"}").getBytes(StandardCharsets.UTF_8));
        return r;
    }

    private int run(MockHttpServletRequest r, MockHttpServletResponse res) throws Exception {
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(r, res, chain);
        return res.getStatus();
    }

    private int status(MockHttpServletRequest r) throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(r, res, chain);
        return chain.getRequest() == null ? res.getStatus() : 200;
    }

    @Test
    void disabledIsANoOp() throws Exception {
        props.setEnabled(false);
        props.setLogin(new Policy(1, 60, 0, 0));
        build();
        for (int i = 0; i < 5; i++) {
            assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(200);
        }
    }

    @Test
    void loginBlockedAfterLimitWith429RetryAfterAndJsonBody() throws Exception {
        props.setLogin(new Policy(2, 60, 0, 0));
        props.setLoginAccount(new Policy(1000, 900, 0, 0));
        build();
        assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(200);
        assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(200);
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        now.addAndGet(15_000);
        filter.doFilter(login("203.0.113.1", "a@b.com"), res, chain);
        assertThat(chain.getRequest()).isNull();
        assertThat(res.getStatus()).isEqualTo(429);
        assertThat(res.getHeader("Retry-After")).isEqualTo("45");
        assertThat(res.getContentType()).startsWith("application/json");
        assertThat(res.getContentAsString()).contains("\"status\":429").contains("\"error\":\"Too Many Requests\"")
                .contains("\"message\"").doesNotContain("redis").doesNotContain("203.0.113.1");
    }

    @Test
    void windowResetRestoresAccess() throws Exception {
        props.setLogin(new Policy(1, 60, 0, 0));
        build();
        assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(200);
        assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(429);
        now.addAndGet(60_000);
        assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(200);
    }

    @Test
    void perAccountLimitAppliesAcrossDifferentIpsAndHashesCaseInsensitively() throws Exception {
        props.setLoginAccount(new Policy(3, 900, 0, 0));
        build();
        assertThat(status(login("203.0.113.1", "Victim@Example.com"))).isEqualTo(200);
        assertThat(status(login("203.0.113.2", "victim@example.com"))).isEqualTo(200);
        assertThat(status(login("203.0.113.3", " victim@example.com "))).isEqualTo(200);
        assertThat(status(login("203.0.113.4", "VICTIM@example.com"))).isEqualTo(429);
        assertThat(status(login("203.0.113.4", "someone-else@example.com"))).isEqualTo(200);
    }

    @Test
    void loginBodyIsReplayedIntactToTheController() throws Exception {
        MockHttpServletRequest r = login("203.0.113.1", "a@b.com");
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(r, new MockHttpServletResponse(), chain);
        HttpServletRequest seen = (HttpServletRequest) chain.getRequest();
        String body = new String(seen.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(body).isEqualTo("{\"email\":\"a@b.com\",\"password\":\"x\"}");
    }

    @Test
    void oversizedLoginBodyIsRejectedWith413AndMalformedSmallBodyStillPasses() throws Exception {
        MockHttpServletRequest big = req("POST", "/api/auth/login", "203.0.113.1");
        big.setContent(("{\"email\":\"a@b.com\",\"pad\":\"" + "x".repeat(20_000) + "\"}").getBytes(StandardCharsets.UTF_8));
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse bigResp = new MockHttpServletResponse();
        filter.doFilter(big, bigResp, chain);
        assertThat(bigResp.getStatus()).isEqualTo(413);          // must not dodge the per-account limit
        assertThat(chain.getRequest()).isNull();                 // never reached the controller

        MockHttpServletRequest bad = req("POST", "/api/auth/login", "203.0.113.2");
        bad.setContent("not json".getBytes(StandardCharsets.UTF_8));
        assertThat(status(bad)).isEqualTo(200);
    }

    @Test
    void perClassThresholdsAreIndependentAndConfigurable() throws Exception {
        props.setRegister(new Policy(1, 60, 0, 0));
        props.setRefresh(new Policy(2, 60, 0, 0));
        props.setAuthOther(new Policy(3, 60, 0, 0));
        props.setGeneralIp(new Policy(4, 60, 0, 0));
        build();
        String ip = "203.0.113.5";
        assertThat(status(req("POST", "/api/auth/register", ip))).isEqualTo(200);
        assertThat(status(req("POST", "/api/auth/register", ip))).isEqualTo(429);
        assertThat(status(req("POST", "/api/auth/refresh", ip))).isEqualTo(200);
        assertThat(status(req("POST", "/api/auth/refresh", ip))).isEqualTo(200);
        assertThat(status(req("POST", "/api/auth/refresh", ip))).isEqualTo(429);
        for (int i = 0; i < 3; i++) {
            assertThat(status(req("POST", "/api/auth/logout", ip))).isEqualTo(200);
        }
        assertThat(status(req("POST", "/api/auth/logout", ip))).isEqualTo(429);
        for (int i = 0; i < 4; i++) {
            assertThat(status(req("GET", "/api/jobs", ip))).isEqualTo(200);
        }
        assertThat(status(req("GET", "/api/jobs", ip))).isEqualTo(429);
    }

    @Test
    void differentClientsAreIndependent() throws Exception {
        props.setLogin(new Policy(1, 60, 0, 0));
        build();
        assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(200);
        assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(429);
        assertThat(status(login("203.0.113.2", "c@d.com"))).isEqualTo(200);
    }

    @Test
    void spoofedXffFromUntrustedPeerCannotMintFreshBuckets() throws Exception {
        props.setLogin(new Policy(1, 60, 0, 0));
        build();
        for (int i = 0; i < 4; i++) {
            MockHttpServletRequest r = login("203.0.113.9", "a" + i + "@b.com");
            r.addHeader("X-Forwarded-For", "10.0.0." + i);
            assertThat(status(r)).isEqualTo(i == 0 ? 200 : 429);
        }
    }

    @Test
    void viaTrustedProxyLeftmostSpoofIsIgnored() throws Exception {
        props.setLogin(new Policy(1, 60, 0, 0));
        build();
        MockHttpServletRequest a = login("127.0.0.1", "a@b.com");
        a.addHeader("X-Forwarded-For", "1.1.1.1, 198.51.100.7");
        MockHttpServletRequest b = login("127.0.0.1", "c@d.com");
        b.addHeader("X-Forwarded-For", "2.2.2.2, 198.51.100.7"); // different spoof, same real client
        MockHttpServletRequest other = login("127.0.0.1", "e@f.com");
        other.addHeader("X-Forwarded-For", "198.51.100.8");
        assertThat(status(a)).isEqualTo(200);
        assertThat(status(b)).isEqualTo(429);
        assertThat(status(other)).isEqualTo(200);
    }

    @Test
    void exemptPathsAndPreflightAreNeverLimited() throws Exception {
        props.setGeneralIp(new Policy(1, 60, 0, 0));
        props.setLogin(new Policy(1, 60, 0, 0));
        build();
        for (int i = 0; i < 5; i++) {
            assertThat(status(req("GET", "/actuator/health", "203.0.113.1"))).isEqualTo(200);
            assertThat(status(req("GET", "/api/diagnostics/ai", "203.0.113.1"))).isEqualTo(200);
            assertThat(status(req("OPTIONS", "/api/auth/login", "203.0.113.1"))).isEqualTo(200);
        }
    }

    @Test
    void sseStylePostIsNotBrokenByFilter() throws Exception {
        MockHttpServletRequest r = req("POST", "/api/copilot/stream", "203.0.113.1");
        assertThat(status(r)).isEqualTo(200); // filter only counts general-ip here; AI limit is post-auth
    }

    // ---- Redis outage policy at the filter level ----

    @Test
    void redisDownAuthPathStaysUsableButBoundedByStrictLocalLimit() throws Exception {
        redis.down = true;
        props.setLogin(new Policy(2, 60, 0, 0));
        build();
        assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(200);
        assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(200);
        assertThat(status(login("203.0.113.1", "a@b.com"))).isEqualTo(429);
    }

    @Test
    void redisDownAndLocalExhaustedAuthIs503WithRetryAfterButApiStaysOpen() throws Exception {
        redis.down = true;
        RateLimitService svc = new RateLimitService(props, redis, new LocalRateLimitStore(1, now::get), now::get);
        filter = new RateLimitFilter(svc, new ClientIpResolver(props.getTrustedProxies()));
        assertThat(status(req("GET", "/api/jobs", "203.0.113.1"))).isEqualTo(200); // takes the only slot
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(login("203.0.113.2", "a@b.com"), res, chain);
        assertThat(chain.getRequest()).isNull();
        assertThat(res.getStatus()).isEqualTo(503);
        assertThat(res.getHeader("Retry-After")).isNotNull();
        assertThat(status(req("GET", "/api/jobs", "203.0.113.3"))).isEqualTo(200); // general API fails open
    }

    @Test
    void defaultsAreEnabledAndSane() {
        RateLimitProperties d = new RateLimitProperties();
        assertThat(d.isEnabled()).isTrue();
        assertThat(d.getLogin().getBurst()).isEqualTo(5);
        assertThat(d.getLoginAccount().getBurst()).isEqualTo(10);
        assertThat(d.getLoginAccount().getBurstWindowSeconds()).isEqualTo(900);
        assertThat(d.getRegister().getBurst()).isEqualTo(3);
        assertThat(d.getTrustedProxies()).containsExactly("127.0.0.1/32", "::1/128", "172.16.0.0/12");
        assertThat(List.of(d.getAi().getBurst(), d.getGeneralUser().getBurst())).containsExactly(15, 300);
    }
}
