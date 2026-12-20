package ai.careerpilot.security;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final RateLimitFilter rateLimitFilter;
    private final RestAuthenticationEntryPoint authenticationEntryPoint;
    private final String allowedOrigins;

    public SecurityConfig(
            JwtAuthFilter jwtAuthFilter,
            RateLimitFilter rateLimitFilter,
            RestAuthenticationEntryPoint authenticationEntryPoint,
            @Value("${security.cors.allowed-origins}") String allowedOrigins) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.rateLimitFilter = rateLimitFilter;
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.allowedOrigins = allowedOrigins;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /**
     * Public (unauthenticated) allow-list. Deliberately minimal: auth bootstrap plus the two
     * actuator probes (liveness + build-info; {@code info} exposes nothing because no
     * {@code info.*} contributors are configured). Everything else needs a valid access token.
     * {@code SecurityConfigAuthorizationTest} pins this list so it cannot silently grow.
     */
    static final String[] PUBLIC_PATHS = {
        "/api/auth/**",
        "/actuator/health",
        "/actuator/info"
    };

    /** Reachable by any authenticated user (feature-detection used by the logged-in web UI). */
    static final String[] AUTHENTICATED_DIAGNOSTICS = {
        "/api/diagnostics/application-submission"
    };

    /** Platform-admin only — whole prefixes. */
    static final String[] ADMIN_PATHS = {
        "/api/enterprise/**",
        "/api/company-discovery/**",
        "/api/diagnostics/**",
        "/api/ai/**",
        "/actuator/**"          // everything except health/info, which are matched earlier
    };

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, Environment env) throws Exception {
        // Swagger / OpenAPI: springdoc is also disabled in application-prod.yml, but do not rely
        // on a single control — in the prod profile the paths are ADMIN-only even if re-enabled.
        boolean prod = env.acceptsProfiles(Profiles.of("prod"));
        String[] docsPaths = {"/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html"};

        http
            .csrf(csrf -> csrf.disable())
            .cors(c -> c.configurationSource(corsSource()))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(e -> e.authenticationEntryPoint(authenticationEntryPoint))
            .authorizeHttpRequests(a -> {
                // Internal servlet re-dispatches (async completion for SSE, error
                // rendering, forwards) carry no SecurityContext. Spring Security 6
                // filters them by default, which throws "AccessDeniedException:
                // Access Denied" on every Copilot SSE completion and masks real
                // errors. They were already authorized on the initial REQUEST
                // dispatch, so permit them here. External calls are always REQUEST.
                a.dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR, DispatcherType.FORWARD).permitAll();

                a.requestMatchers(PUBLIC_PATHS).permitAll();
                if (prod) {
                    a.requestMatchers(docsPaths).hasRole("ADMIN");
                } else {
                    a.requestMatchers(docsPaths).permitAll();
                }

                // Order matters: first match wins.
                a.requestMatchers(AUTHENTICATED_DIAGNOSTICS).authenticated();
                a.requestMatchers(ADMIN_PATHS).hasRole("ADMIN");

                // Cost-bearing / platform-wide maintenance operations on otherwise user-facing
                // controllers. Pure reads used by the logged-in web UI stay authenticated.
                a.requestMatchers(HttpMethod.POST,
                        "/api/jobs/embeddings/backfill",
                        "/api/jobs/enrich/backfill",
                        "/api/jobs/dedup/backfill",
                        "/api/jobs/discovery/backfill",
                        "/api/jobs/discovery/backfill/*",
                        "/api/jobs/*/enrich",
                        "/api/daily-discovery/run",
                        "/api/workflow/register",
                        "/api/execution/validate-page").hasRole("ADMIN");
                a.requestMatchers(HttpMethod.GET, "/api/jobs/discovery/audit").hasRole("ADMIN");

                a.anyRequest().authenticated();
            })
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(rateLimitFilter, JwtAuthFilter.class);
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsSource() {
        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(origins); // exact origins only — no wildcards, no patterns
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept"));
        cfg.setExposedHeaders(List.of("Retry-After")); // lets the web client honour 429 back-off
        cfg.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }
}
