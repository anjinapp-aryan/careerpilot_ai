package ai.careerpilot.security.ratelimit;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** Classification path must ignore forwarded-prefix rewriting and normalise path noise. */
class RateLimitPathsPathTest {

    @Test
    void stripsForwardedContextPathPrefix() {
        MockHttpServletRequest r = new MockHttpServletRequest("POST", "/api/diagnostics/api/auth/login");
        r.setContextPath("/api/diagnostics");
        assertThat(RateLimitPaths.path(r)).isEqualTo("/api/auth/login");
    }

    @Test
    void prefersServletPathOverRequestUri() {
        MockHttpServletRequest r = new MockHttpServletRequest("POST", "/x/api/auth/login");
        r.setServletPath("/api/auth/login");
        assertThat(RateLimitPaths.path(r)).isEqualTo("/api/auth/login");
    }

    @Test
    void normalisesSlashesAndPathParams() {
        assertThat(RateLimitPaths.normalize("//api//auth/login/")).isEqualTo("/api/auth/login");
        assertThat(RateLimitPaths.normalize("/api/auth;jsessionid=1/login")).isEqualTo("/api/auth/login");
        assertThat(RateLimitPaths.normalize("")).isEqualTo("/");
    }
}
