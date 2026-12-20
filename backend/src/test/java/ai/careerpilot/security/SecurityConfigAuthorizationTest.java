package ai.careerpilot.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pins the URL-level authorization of the REAL {@link SecurityConfig} filter chain (real
 * {@link JwtAuthFilter}/{@link RateLimitFilter}/entry point, catch-all probe controller, no DB).
 * If anyone widens the permitAll list or drops an ADMIN rule this fails.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = SecurityConfigAuthorizationTest.Cfg.class)
@TestPropertySource(properties = "security.cors.allowed-origins=http://localhost:5173")
class SecurityConfigAuthorizationTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import(SecurityConfig.class)
    static class Cfg {
        @Bean JwtAuthFilter jwtAuthFilter() { return new JwtAuthFilter(Mockito.mock(JwtService.class)); }
        @Bean RateLimitFilter rateLimitFilter() { return new RateLimitFilter(Mockito.mock(ai.careerpilot.security.ratelimit.RateLimitService.class), Mockito.mock(ai.careerpilot.security.ratelimit.ClientIpResolver.class)); }
        @Bean RestAuthenticationEntryPoint entryPoint() { return new RestAuthenticationEntryPoint(); }
        @Bean Probe probe() { return new Probe(); }
    }

    @RestController
    static class Probe {
        @RequestMapping("/**")
        public String any() { return "ok"; }
    }

    @Autowired WebApplicationContext ctx;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(ctx).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    private MockHttpServletRequestBuilder req(HttpMethod m, String path) {
        return request(m, path);
    }

    private static final String[][] ADMIN_ONLY = {
        {"GET", "/api/enterprise/connectors"},
        {"GET", "/api/enterprise/connectors/statistics"},
        {"POST", "/api/enterprise/connectors/11111111-1111-1111-1111-111111111111/enable"},
        {"POST", "/api/enterprise/connectors/11111111-1111-1111-1111-111111111111/disable"},
        {"POST", "/api/enterprise/connectors/11111111-1111-1111-1111-111111111111/sync"},
        {"POST", "/api/enterprise/connectors/sync-all"},
        {"POST", "/api/enterprise/connectors/sync-failed"},
        {"GET", "/api/company-discovery/candidates"},
        {"POST", "/api/company-discovery/11111111-1111-1111-1111-111111111111/approve"},
        {"POST", "/api/company-discovery/11111111-1111-1111-1111-111111111111/reject"},
        {"POST", "/api/company-discovery/run"},
        {"GET", "/api/diagnostics/ai"},
        {"GET", "/api/diagnostics/workflow"},
        {"GET", "/api/diagnostics/browser"},
        {"GET", "/api/diagnostics/observability"},
        {"GET", "/api/diagnostics/career-memory"},
        {"GET", "/api/diagnostics/operations/queues"},
        {"GET", "/api/diagnostics/job-providers/enterprise"},
        {"GET", "/api/ai/health"},
        {"GET", "/api/ai/stats"},
        {"GET", "/api/ai/providers"},
        {"GET", "/api/ai/router/status"},
        {"GET", "/actuator/metrics"},
        {"GET", "/actuator/prometheus"},
        {"POST", "/api/jobs/embeddings/backfill"},
        {"POST", "/api/jobs/enrich/backfill"},
        {"POST", "/api/jobs/dedup/backfill"},
        {"POST", "/api/jobs/discovery/backfill"},
        {"POST", "/api/jobs/discovery/backfill/adzuna"},
        {"POST", "/api/jobs/22222222-2222-2222-2222-222222222222/enrich"},
        {"GET", "/api/jobs/discovery/audit"},
        {"POST", "/api/daily-discovery/run"},
        {"POST", "/api/workflow/register"},
        {"POST", "/api/execution/validate-page"},
    };

    private static final String[][] PUBLIC = {
        {"POST", "/api/auth/login"},
        {"POST", "/api/auth/register"},
        {"GET", "/actuator/health"},
        {"GET", "/actuator/info"},
    };

    /** Authenticated, any role — user-owned or feature-detection routes the web UI relies on. */
    private static final String[][] USER_ACCESSIBLE = {
        {"GET", "/api/diagnostics/application-submission"},
        {"POST", "/api/jobs/discovery/run"},
        {"GET", "/api/jobs"},
        {"POST", "/api/jobs"},
        {"GET", "/api/jobs/by-ids"},
        {"GET", "/api/jobs/22222222-2222-2222-2222-222222222222/enrichment"},
        {"POST", "/api/applications"},
        {"GET", "/api/applications"},
        {"GET", "/api/execution/pending"},
        {"POST", "/api/execution/approve/33333333-3333-3333-3333-333333333333"},
        {"GET", "/api/dashboard"},
    };

    @Test
    void anonymousIsRejectedWith401OnEveryProtectedRoute() throws Exception {
        for (String[][] group : new String[][][] {ADMIN_ONLY, USER_ACCESSIBLE}) {
            for (String[] e : group) {
                mvc.perform(req(HttpMethod.valueOf(e[0]), e[1]))
                        .andExpect(status().isUnauthorized());
            }
        }
    }

    @Test
    void publicAllowListIsReachableAnonymously() throws Exception {
        for (String[] e : PUBLIC) {
            mvc.perform(req(HttpMethod.valueOf(e[0]), e[1])).andExpect(status().isOk());
        }
    }

    @Test
    void ordinaryUserAndLegacyOwnerGet403OnAdminRoutes() throws Exception {
        for (String role : new String[] {"USER", "OWNER"}) {
            for (String[] e : ADMIN_ONLY) {
                mvc.perform(req(HttpMethod.valueOf(e[0]), e[1]).with(user("u").roles(role)))
                        .andExpect(status().isForbidden());
            }
        }
    }

    @Test
    void adminReachesAdminRoutes() throws Exception {
        for (String[] e : ADMIN_ONLY) {
            mvc.perform(req(HttpMethod.valueOf(e[0]), e[1]).with(user("a").roles("ADMIN")))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void ordinaryUserKeepsUserAccessibleRoutes() throws Exception {
        for (String[] e : USER_ACCESSIBLE) {
            mvc.perform(req(HttpMethod.valueOf(e[0]), e[1]).with(user("u").roles("USER")))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void publicAllowListIsExactlyTheDocumentedOne() {
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                new String[] {"/api/auth/**", "/actuator/health", "/actuator/info"},
                SecurityConfig.PUBLIC_PATHS);
    }

    @Test
    void swaggerIsPermittedOutsideProd() throws Exception {
        mvc.perform(req(HttpMethod.GET, "/swagger-ui/index.html")).andExpect(status().isOk());
        mvc.perform(req(HttpMethod.GET, "/v3/api-docs")).andExpect(status().isOk());
    }
}
