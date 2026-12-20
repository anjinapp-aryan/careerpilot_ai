package ai.careerpilot.security.ratelimit;

import ai.careerpilot.security.AuthenticatedUser;
import ai.careerpilot.security.ratelimit.RateLimitProperties.Policy;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class UserRateLimitInterceptorTest {

    private final AtomicLong now = new AtomicLong(1_000_000);
    private RateLimitProperties props;
    private UserRateLimitInterceptor interceptor;

    @BeforeEach
    void setUp() {
        props = new RateLimitProperties();
        props.setEnabled(true);
        rebuild();
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void rebuild() {
        RateLimitService svc = new RateLimitService(props, new FakeRedisStore(now::get),
                new LocalRateLimitStore(1000, now::get), now::get);
        interceptor = new UserRateLimitInterceptor(svc);
    }

    private static void authenticateAs(UUID id) {
        AuthenticatedUser u = new AuthenticatedUser(id, UUID.randomUUID(), "x@y.z", "USER");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, null, List.of()));
    }

    private boolean call(String method, String path, MockHttpServletResponse res) throws Exception {
        return interceptor.preHandle(new MockHttpServletRequest(method, path), res, new Object());
    }

    @Test
    void aiEndpointLimitedPerUserWith429AndRetryAfter() throws Exception {
        props.setAi(new Policy(2, 60, 0, 0));
        rebuild();
        UUID user = UUID.randomUUID();
        authenticateAs(user);
        assertThat(call("POST", "/api/copilot/stream", new MockHttpServletResponse())).isTrue();
        assertThat(call("POST", "/api/copilot/stream", new MockHttpServletResponse())).isTrue();
        MockHttpServletResponse res = new MockHttpServletResponse();
        assertThat(call("POST", "/api/workflows/run", res)).isFalse(); // shared AI budget across AI endpoints
        assertThat(res.getStatus()).isEqualTo(429);
        assertThat(res.getHeader("Retry-After")).isEqualTo("60");
    }

    @Test
    void usersAreIndependent() throws Exception {
        props.setAi(new Policy(1, 60, 0, 0));
        rebuild();
        authenticateAs(UUID.randomUUID());
        assertThat(call("POST", "/api/copilot/stream", new MockHttpServletResponse())).isTrue();
        assertThat(call("POST", "/api/copilot/stream", new MockHttpServletResponse())).isFalse();
        authenticateAs(UUID.randomUUID());
        assertThat(call("POST", "/api/copilot/stream", new MockHttpServletResponse())).isTrue();
    }

    @Test
    void nonAiRequestsUseGeneralUserLimitAndAreNotChargedToAi() throws Exception {
        props.setGeneralUser(new Policy(3, 60, 0, 0));
        props.setAi(new Policy(1, 60, 0, 0));
        rebuild();
        authenticateAs(UUID.randomUUID());
        for (int i = 0; i < 3; i++) {
            assertThat(call("GET", "/api/jobs", new MockHttpServletResponse())).isTrue();
        }
        MockHttpServletResponse res = new MockHttpServletResponse();
        assertThat(call("GET", "/api/jobs", res)).isFalse();
        assertThat(res.getStatus()).isEqualTo(429);
    }

    @Test
    void unauthenticatedExemptAuthAsyncAndDisabledAreSkipped() throws Exception {
        props.setGeneralUser(new Policy(1, 60, 0, 0));
        rebuild();
        // unauthenticated: governed by the IP filter, not this interceptor
        for (int i = 0; i < 3; i++) {
            assertThat(call("GET", "/api/jobs", new MockHttpServletResponse())).isTrue();
        }
        authenticateAs(UUID.randomUUID());
        for (int i = 0; i < 3; i++) {
            assertThat(call("GET", "/actuator/health", new MockHttpServletResponse())).isTrue();
            assertThat(call("POST", "/api/auth/logout", new MockHttpServletResponse())).isTrue();
            assertThat(call("OPTIONS", "/api/jobs", new MockHttpServletResponse())).isTrue();
        }
        MockHttpServletRequest async = new MockHttpServletRequest("POST", "/api/copilot/stream");
        async.setDispatcherType(DispatcherType.ASYNC);
        for (int i = 0; i < 3; i++) {
            assertThat(interceptor.preHandle(async, new MockHttpServletResponse(), new Object())).isTrue();
        }
        props.setEnabled(false);
        props.setGeneralUser(new Policy(0, 60, 0, 0));
        rebuild();
        assertThat(call("GET", "/api/jobs", new MockHttpServletResponse())).isTrue();
    }
}
