package ai.careerpilot.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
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

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Under the {@code prod} profile Swagger/OpenAPI must not be anonymously reachable. */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ActiveProfiles("prod")
@ContextConfiguration(classes = SecurityConfigProdProfileTest.Cfg.class)
@TestPropertySource(properties = "security.cors.allowed-origins=http://localhost:5173")
class SecurityConfigProdProfileTest {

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

    @Test
    void swaggerRequiresAdminInProd() throws Exception {
        for (String p : new String[] {"/swagger-ui/index.html", "/swagger-ui.html", "/v3/api-docs"}) {
            mvc.perform(get(p)).andExpect(status().isUnauthorized());
            mvc.perform(get(p).with(user("u").roles("USER"))).andExpect(status().isForbidden());
            mvc.perform(get(p).with(user("a").roles("ADMIN"))).andExpect(status().isOk());
        }
    }
}
