package ai.careerpilot.security.ratelimit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitPathsTest {

    @Test
    void authClasses() {
        assertThat(RateLimitPaths.authClass("POST", "/api/auth/login")).isEqualTo(RateLimitClass.LOGIN_IP);
        assertThat(RateLimitPaths.authClass("POST", "/api/auth/register")).isEqualTo(RateLimitClass.REGISTER);
        assertThat(RateLimitPaths.authClass("POST", "/api/auth/refresh")).isEqualTo(RateLimitClass.REFRESH);
        assertThat(RateLimitPaths.authClass("POST", "/api/auth/logout")).isEqualTo(RateLimitClass.AUTH_OTHER);
        assertThat(RateLimitPaths.authClass("GET", "/api/auth/login")).isEqualTo(RateLimitClass.AUTH_OTHER);
        assertThat(RateLimitPaths.authClass("GET", "/api/jobs")).isNull();
    }

    @Test
    void exemptions() {
        assertThat(RateLimitPaths.exempt("GET", "/actuator/health")).isTrue();
        assertThat(RateLimitPaths.exempt("GET", "/actuator/health/liveness")).isTrue();
        assertThat(RateLimitPaths.exempt("GET", "/api/diagnostics/ai")).isTrue();
        assertThat(RateLimitPaths.exempt("OPTIONS", "/api/auth/login")).isTrue();
        assertThat(RateLimitPaths.exempt("GET", "/actuator/prometheus")).isFalse();
        assertThat(RateLimitPaths.exempt("POST", "/api/auth/login")).isFalse();
    }

    @Test
    void aiEndpoints() {
        assertThat(RateLimitPaths.isAiEndpoint("POST", "/api/copilot/stream")).isTrue();
        assertThat(RateLimitPaths.isAiEndpoint("POST", "/api/workflows/run")).isTrue();
        assertThat(RateLimitPaths.isAiEndpoint("POST", "/api/workflows/abc/resume")).isTrue();
        assertThat(RateLimitPaths.isAiEndpoint("POST", "/api/skill-gap/123/run")).isTrue();
        assertThat(RateLimitPaths.isAiEndpoint("POST", "/api/resumes/123/analyze")).isTrue();
        assertThat(RateLimitPaths.isAiEndpoint("GET", "/api/copilot/stream")).isFalse();
        assertThat(RateLimitPaths.isAiEndpoint("GET", "/api/copilot/conversations")).isFalse();
        assertThat(RateLimitPaths.isAiEndpoint("GET", "/api/skill-gap/123/latest")).isFalse();
    }
}
