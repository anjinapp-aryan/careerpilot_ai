package ai.careerpilot.security.qa;

import ai.careerpilot.security.JwtAuthFilter;
import ai.careerpilot.security.JwtService;
import ai.careerpilot.security.RateLimitFilter;
import ai.careerpilot.security.RestAuthenticationEntryPoint;
import ai.careerpilot.security.SecurityConfig;
import ai.careerpilot.security.ratelimit.ClientIpResolver;
import ai.careerpilot.security.ratelimit.LocalRateLimitStore;
import ai.careerpilot.security.ratelimit.RateLimitProperties;
import ai.careerpilot.security.ratelimit.RateLimitService;
import ai.careerpilot.security.ratelimit.RateLimitWebConfig;
import ai.careerpilot.security.ratelimit.UserRateLimitInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.filter.ForwardedHeaderFilter;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * AGENT F (independent QA). Reproduces the PRODUCTION filter stack: Spring's ForwardedHeaderFilter (active in prod
 * because server.forward-headers-strategy=framework) in front of the REAL SecurityConfig / RateLimitFilter /
 * UserRateLimitInterceptor / JwtAuthFilter / JwtService, with real in-memory rate-limit counters.
 *
 * <p>Defect H1 is fixed: classification uses RateLimitPaths.path(request), which ignores X-Forwarded-Prefix.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ForwardedPrefixRateLimitBypassQaTest.Cfg.class)
@TestPropertySource(properties = {
        "security.cors.allowed-origins=http://localhost:5173",
        "security.jwt.secret=0123456789abcdef0123456789abcdef0123456789abcdef",
        "security.jwt.access-token-ttl-minutes=15"})
class ForwardedPrefixRateLimitBypassQaTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, RateLimitWebConfig.class})
    static class Cfg {
        @Bean RateLimitProperties props() { RateLimitProperties p = new RateLimitProperties(); p.setEnabled(true); return p; }
        @Bean ClientIpResolver ips(RateLimitProperties p) { return new ClientIpResolver(p.getTrustedProxies()); }
        @Bean RateLimitService svc(RateLimitProperties p) {
            return new RateLimitService(p, null, new LocalRateLimitStore(10_000), System::currentTimeMillis);
        }
        @Bean RateLimitFilter rateLimitFilter(RateLimitService s, ClientIpResolver i) { return new RateLimitFilter(s, i); }
        @Bean UserRateLimitInterceptor interceptor(RateLimitService s) { return new UserRateLimitInterceptor(s); }
        @Bean JwtService jwt() { return new JwtService(); }
        @Bean JwtAuthFilter jwtAuthFilter(JwtService j) { return new JwtAuthFilter(j); }
        @Bean RestAuthenticationEntryPoint entryPoint() { return new RestAuthenticationEntryPoint(); }
        @Bean Probe probe() { return new Probe(); }
    }

    @RestController
    static class Probe {
        @RequestMapping("/**")
        public String any() { return "ok"; }
    }

    @Autowired WebApplicationContext ctx;
    @Autowired JwtService jwt;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(ctx)
                .addFilters(new ForwardedHeaderFilter())               // same as prod (framework strategy)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    private static final java.util.concurrent.atomic.AtomicInteger IPS = new java.util.concurrent.atomic.AtomicInteger(1);
    private String ip = "198.51.100.1";

    @BeforeEach
    void freshIp() { ip = "198.51.100." + (IPS.incrementAndGet() % 250 + 1); } // counters are shared per context

    private MockHttpServletRequestBuilder attacker(String path) {
        return post(path).with(r -> { r.setRemoteAddr(ip); return r; })   // untrusted peer, real client IP
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"victim" + ip.replace('.', '_') + "@example.com\",\"password\":\"guess\"}");
    }

    private int countNon429(String path, String prefixHeader, int n) throws Exception {
        int ok = 0;
        for (int i = 0; i < n; i++) {
            MockHttpServletRequestBuilder b = attacker(path);
            if (prefixHeader != null) b.header("X-Forwarded-Prefix", prefixHeader);
            if (mvc.perform(b).andReturn().getResponse().getStatus() != 429) ok++;
        }
        return ok;
    }

    @Test
    void oversizedLoginAndRegisterBodiesAreRejectedWith413() throws Exception {
        String pad = "{\"email\":\"v@example.com\",\"password\":\"x\",\"pad\":\"" + "A".repeat(9000) + "\"}";
        for (String p : new String[]{"/api/auth/login", "/api/auth/register"}) {
            int st = mvc.perform(post(p).with(r -> { r.setRemoteAddr("203.0.113.90"); return r; })
                    .contentType(MediaType.APPLICATION_JSON).content(pad)).andReturn().getResponse().getStatus();
            assertThat(st).as(p).isEqualTo(413);
        }
    }

    @Test
    void baseline_loginIsLimitedTo5PerMinutePerIp() throws Exception {
        assertThat(countNon429("/api/auth/login", null, 30)).isEqualTo(5);
    }

    @Test
    void xForwardedPrefixOfDiagnosticsNoLongerExemptsLoginFromRateLimiting() throws Exception {
        // Client-controlled header; nginx (deployment/nginx/careerpilot.conf) does not strip/overwrite it.
        int notLimited = countNon429("/api/auth/login", "/api/diagnostics", 200);
        assertThat(notLimited).as("same 5/min login limit as without the header").isEqualTo(5);
    }

    @Test
    void anyOtherPrefixNoLongerDowngradesLoginToTheGeneralIpBucket() throws Exception {
        // RateLimitPaths.authClass() no longer recognises "/x/api/auth/login" as an auth path.
        int notLimited = countNon429("/api/auth/login", "/x", 300);
        assertThat(notLimited).isEqualTo(5);
    }

    @Test
    void prefixTrickStillRoutesButIsNoLongerUsableToBypass() throws Exception {
        int status = mvc.perform(attacker("/api/auth/login").header("X-Forwarded-Prefix", "/api/diagnostics"))
                .andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(200);              // reached the (probe) handler: request is fully functional
    }

    @Test
    void perUserAiLimitIsNoLongerBypassed() throws Exception {
        String token = jwt.issueAccessToken(UUID.randomUUID(), UUID.randomUUID(), "u@example.com", "USER");
        int normal = 0;
        for (int i = 0; i < 40; i++) {
            if (mvc.perform(post("/api/copilot/stream").header("Authorization", "Bearer " + token)
                    .with(r -> { r.setRemoteAddr("203.0.113.78"); return r; })).andReturn().getResponse().getStatus() != 429) normal++;
        }
        assertThat(normal).as("AI class burst is 15/min").isEqualTo(15);

        String token2 = jwt.issueAccessToken(UUID.randomUUID(), UUID.randomUUID(), "u2@example.com", "USER");
        int bypass = 0;
        for (int i = 0; i < 100; i++) {
            if (mvc.perform(post("/api/copilot/stream").header("Authorization", "Bearer " + token2)
                    .header("X-Forwarded-Prefix", "/api/diagnostics")
                    .with(r -> { r.setRemoteAddr("203.0.113.79"); return r; })).andReturn().getResponse().getStatus() != 429) bypass++;
        }
        assertThat(bypass).as("AI limit still 15/min with the header").isEqualTo(15);
    }
}
