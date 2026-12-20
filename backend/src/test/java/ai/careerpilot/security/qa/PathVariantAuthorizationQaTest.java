package ai.careerpilot.security.qa;

import ai.careerpilot.security.JwtAuthFilter;
import ai.careerpilot.security.JwtService;
import ai.careerpilot.security.RateLimitFilter;
import ai.careerpilot.security.RestAuthenticationEntryPoint;
import ai.careerpilot.security.SecurityConfig;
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
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * AGENT F (independent QA): path/method-matching bypass attempts against the REAL SecurityConfig with REAL
 * Spring MVC routing (exact-path probe mappings, no catch-all), so a variant only counts as a bypass if BOTH the
 * security matcher lets it through AND MVC would route it to the protected handler.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = PathVariantAuthorizationQaTest.Cfg.class)
@TestPropertySource(properties = "security.cors.allowed-origins=http://localhost:5173")
class PathVariantAuthorizationQaTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import(SecurityConfig.class)
    static class Cfg {
        @Bean JwtAuthFilter jwtAuthFilter() { return new JwtAuthFilter(Mockito.mock(JwtService.class)); }
        @Bean RateLimitFilter rateLimitFilter() {
            return new RateLimitFilter(Mockito.mock(ai.careerpilot.security.ratelimit.RateLimitService.class),
                    Mockito.mock(ai.careerpilot.security.ratelimit.ClientIpResolver.class));
        }
        @Bean RestAuthenticationEntryPoint entryPoint() { return new RestAuthenticationEntryPoint(); }
        @Bean Probe probe() { return new Probe(); }
    }

    @RestController
    static class Probe {
        @RequestMapping({"/api/diagnostics/ai", "/api/diagnostics/browser", "/api/ai/health", "/api/enterprise/connectors",
                "/api/company-discovery/run",
                "/actuator/prometheus", "/actuator/metrics", "/actuator/env", "/actuator/health/liveness",
                "/api/diagnostics/application-submission", "/api/jobs", "/api/missions", "/api/auth/logout-all"})
        public String any() { return "ok"; }

        // Mirror the REAL controllers' verbs exactly (JobController/DailyDiscoveryController/WorkflowRegistryController/ExecutionController).
        @org.springframework.web.bind.annotation.PostMapping({"/api/jobs/embeddings/backfill", "/api/jobs/{id}/enrich",
                "/api/daily-discovery/run", "/api/workflow/register", "/api/execution/validate-page"})
        public String post() { return "ok"; }

        @org.springframework.web.bind.annotation.GetMapping("/api/jobs/discovery/audit")
        public String get() { return "ok"; }
    }

    @Autowired WebApplicationContext ctx;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(ctx).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    /** @return HTTP status, or -1 when the firewall/container rejected the request outright (also a block). */
    private int status(HttpMethod m, String path, boolean asUser) {
        try {
            var b = request(m, path);
            if (asUser) b = b.with(user("u@x.io").roles("USER"));
            return mvc.perform(b).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            return -1;
        }
    }

    private static final String[] ADMIN_TARGETS = {
            "/api/diagnostics/ai", "/api/diagnostics/browser", "/api/ai/health", "/api/enterprise/connectors",
            "/actuator/prometheus", "/actuator/metrics", "/actuator/env", "/actuator/health/liveness"};

    @Test
    void userRoleNeverReachesAdminTargetsThroughAnyPathVariant() {
        List<String> leaks = new ArrayList<>();
        for (String base : ADMIN_TARGETS) {
            String[] variants = {base, base + "/", base + "//", base + ".json", base + ";jsessionid=1", base + "?x=1",
                    base.replaceFirst("/api/", "/api//"), base.replaceFirst("/api/", "/api/./"),
                    base.replaceFirst("/api/", "/api/x/../"), base.replace("/api/", "/%61pi/"), base + "%2f",
                    base.toUpperCase(), base + "%00", base + "/%2e%2e/jobs", base.replaceFirst("(/[^/]+)$", "/%2e%2e$1"),
                    base + "#frag", base.replace("/", "\\")};
            for (String v : variants) {
                for (HttpMethod m : new HttpMethod[]{HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE,
                        HttpMethod.PATCH, HttpMethod.HEAD, HttpMethod.OPTIONS, HttpMethod.TRACE}) {
                    int s = status(m, v, true);
                    // CORS preflight (OPTIONS) legitimately answers 200/403 without reaching a handler; require "no handler output".
                    if (s == 200 && m != HttpMethod.OPTIONS) leaks.add(m + " " + v + " -> 200");
                }
            }
        }
        assertThat(leaks).isEmpty();
    }

    @Test
    void adminOnlyMutationsAreAdminOnlyForEveryHttpMethodVariant() {
        List<String> leaks = new ArrayList<>();
        String[] paths = {"/api/jobs/embeddings/backfill", "/api/jobs/11111111-1111-1111-1111-111111111111/enrich",
                "/api/daily-discovery/run", "/api/workflow/register", "/api/execution/validate-page", "/api/jobs/discovery/audit"};
        for (String p : paths) {
            for (String v : new String[]{p, p + "/", p + ".json", p + ";x=1"}) {
                for (HttpMethod m : new HttpMethod[]{HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE, HttpMethod.PATCH}) {
                    if (status(m, v, true) == 200) leaks.add(m + " " + v);
                }
            }
        }
        // NOTE: matchers are HttpMethod-specific (POST/GET). If MVC ever maps these paths for another verb,
        // that verb would silently fall through to anyRequest().authenticated(): the probe only maps ANY method, so
        // any 200 above is a real matcher gap.
        assertThat(leaks).as("verbs/paths where a plain USER reached an admin-only handler").isEmpty();
    }

    @Test
    void unauthenticatedCannotReachProtectedThroughAuthPrefixTricks() {
        for (String p : new String[]{"/api/auth/../jobs", "/api/auth/%2e%2e/jobs", "/api/auth/x/../../missions",
                "/api/auth;/../jobs", "/api/auth/..;/jobs", "/api/jobs/", "/api//jobs", "/api/jobs;a=b", "/API/jobs",
                "/api/auth/logout-all/../../jobs"}) {
            assertThat(status(HttpMethod.GET, p, false)).as(p).isNotEqualTo(200);
        }
    }

    @Test
    void healthSubpathsAndInfoAreNotAnonymouslyOpenBeyondTheTwoPublicProbes() {
        assertThat(status(HttpMethod.GET, "/actuator/health/liveness", false)).isEqualTo(401);
        assertThat(status(HttpMethod.GET, "/actuator/prometheus", false)).isEqualTo(401);
        assertThat(status(HttpMethod.GET, "/actuator/env", false)).isEqualTo(401);
    }

    @Test
    void authenticatedDiagnosticsException_isExactlyOnePath() {
        assertThat(status(HttpMethod.GET, "/api/diagnostics/application-submission", true)).isEqualTo(200);
        assertThat(status(HttpMethod.GET, "/api/diagnostics/application-submission/x", true)).isNotEqualTo(200);
        assertThat(status(HttpMethod.GET, "/api/diagnostics/ai", true)).isEqualTo(403);
    }
}
