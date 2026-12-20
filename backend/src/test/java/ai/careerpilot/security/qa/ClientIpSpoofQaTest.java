package ai.careerpilot.security.qa;

import ai.careerpilot.security.ratelimit.ClientIpResolver;
import ai.careerpilot.security.ratelimit.RateLimitPaths;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** AGENT F (independent QA): X-Forwarded-For spoofing + path classification edge cases. */
class ClientIpSpoofQaTest {

    final ClientIpResolver r = new ClientIpResolver(List.of("127.0.0.1/32", "::1/128", "172.16.0.0/12"));

    MockHttpServletRequest req(String peer, String... xff) {
        MockHttpServletRequest q = new MockHttpServletRequest();
        q.setRemoteAddr(peer);
        for (String x : xff) q.addHeader("X-Forwarded-For", x);
        return q;
    }

    @Test void untrustedPeerCanNeverChooseItsIdentity() {
        assertThat(r.resolve(req("203.0.113.5", "1.2.3.4"))).isEqualTo("203.0.113.5");
        assertThat(r.resolve(req("203.0.113.5", "172.18.0.1", "1.2.3.4"))).isEqualTo("203.0.113.5");
        assertThat(r.resolve(req("2001:db8::5", "1.2.3.4"))).isEqualTo("2001:db8::5");
    }

    @Test void trustedPeerUsesRightmostUntrustedNotLeftmost() {
        assertThat(r.resolve(req("172.18.0.1", "6.6.6.6, 1.2.3.4"))).isEqualTo("1.2.3.4");
        assertThat(r.resolve(req("172.18.0.1", "6.6.6.6", "1.2.3.4"))).isEqualTo("1.2.3.4");          // several header lines
        assertThat(r.resolve(req("172.18.0.1", " 6.6.6.6 ,  1.2.3.4  "))).isEqualTo("1.2.3.4");
        assertThat(r.resolve(req("172.18.0.1", "6.6.6.6, 1.2.3.4, 172.20.0.9"))).isEqualTo("1.2.3.4");
    }

    @Test void malformedEntriesFallBackToThePeerNeverToAttackerText() {
        for (String bad : new String[]{"1.2.3.4:8080", "[2001:db8::1]:443", "1.2.3", "1.2.3.4.5", "999.1.1.1", "evil.example.com",
                "2001:db8::1%eth0", "1.2.3.4, unknown", "'; DROP TABLE x;--", "1.2.3.4\r\nX-Evil: 1", "0x7f.0.0.1", "1.2.3.04x"}) {
            assertThat(r.resolve(req("172.18.0.1", bad))).as(bad).isEqualTo("172.18.0.1");
        }
    }

    @Test void ipv4MappedIpv6IsNormalised() {
        assertThat(r.resolve(req("172.18.0.1", "::ffff:1.2.3.4"))).isEqualTo("1.2.3.4");
    }

    @Test void spoofedTrustedLookingEntriesCannotMaskTheRealClient() {
        // attacker (via a trusted hop) prepends private addresses: they are skipped, the real untrusted one wins
        assertThat(r.resolve(req("127.0.0.1", "10.0.0.1, 172.16.5.5, 8.8.8.8"))).isEqualTo("8.8.8.8");
    }

    // ---- RateLimitPaths ----
    @Test void authPathClassificationEdgeCases() {
        assertThat(RateLimitPaths.authClass("POST", "/api/auth/login")).isNotNull();
        // trailing slash / casing are NOT login-class, but Spring 7 does not route them to the login handler either.
        assertThat(RateLimitPaths.authClass("POST", "/api/auth/login/")).isNotEqualTo(RateLimitPaths.authClass("POST", "/api/auth/login"));
        assertThat(RateLimitPaths.authClass("POST", "/API/AUTH/login")).isNull();
        assertThat(RateLimitPaths.authClass("GET", "/api/auth/login")).isNotEqualTo(RateLimitPaths.authClass("POST", "/api/auth/login"));
    }

    /** Exemption is exactly /api/diagnostics or a sub-path; look-alikes are limited. */
    @Test void exemptionIsExactSegmentBased() {
        assertThat(RateLimitPaths.exempt("POST", "/api/diagnostics")).isTrue();
        assertThat(RateLimitPaths.exempt("POST", "/api/diagnostics/api/auth/login")).isTrue();
        assertThat(RateLimitPaths.exempt("POST", "/api/diagnosticsX")).isFalse();
        assertThat(RateLimitPaths.exempt("POST", "/actuator/health/anything")).isTrue();
    }
}
