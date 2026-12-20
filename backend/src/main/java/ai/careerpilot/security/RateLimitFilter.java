package ai.careerpilot.security;

import ai.careerpilot.security.ratelimit.RateLimitSupport;
import ai.careerpilot.security.ratelimit.ClientIpResolver;
import ai.careerpilot.security.ratelimit.RateLimitClass;
import ai.careerpilot.security.ratelimit.RateLimitPaths;
import ai.careerpilot.security.ratelimit.RateLimitService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Pre-authentication, Redis-backed distributed rate limiter (position: before JwtAuthFilter, wired in
 * SecurityConfig). Handles everything that can be keyed without knowing the user: login (per IP and
 * per account-email hash), register, refresh, other /api/auth/**, and a coarse general per-IP limit.
 * Per-user AI/general limits run after authentication in
 * {@link ai.careerpilot.security.ratelimit.UserRateLimitInterceptor}.
 *
 * <p>Client IP comes from {@link ClientIpResolver} (trusted-proxy aware, right-to-left XFF walk).
 * Failure policy lives in {@link RateLimitService}. {@code /actuator/health}, {@code /api/diagnostics/**}
 * and CORS preflights are exempt. See docs/android-readiness-audit/RATE_LIMITING_CONFIGURATION.md.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final RateLimitService service;
    private final ClientIpResolver ips;
    private final java.util.concurrent.atomic.AtomicLong lastRejectLog = new java.util.concurrent.atomic.AtomicLong();

    public RateLimitFilter(RateLimitService service, ClientIpResolver ips) {
        this.service = service;
        this.ips = ips;
    }

    public boolean isEnabled() {
        return service.isEnabled();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!service.isEnabled()) {
            chain.doFilter(request, response);
            return;
        }
        String method = request.getMethod();
        String path = RateLimitPaths.path(request);
        if (RateLimitPaths.exempt(method, path)) {
            chain.doFilter(request, response);
            return;
        }

        String ip = ips.resolve(request);
        RateLimitClass authClass = RateLimitPaths.authClass(method, path);
        RateLimitClass cls = authClass != null ? authClass : RateLimitClass.GENERAL_IP;

        RateLimitService.Result r = service.check(cls, ip);
        if (!r.allowed()) {
            reject(response, cls, ip, path, r);
            return;
        }

        HttpServletRequest downstream = request;
        if (authClass == RateLimitClass.LOGIN_IP || authClass == RateLimitClass.REGISTER) {
            RateLimitSupport.Peek peek = RateLimitSupport.peekLoginEmailHash(request);
            downstream = peek.request();
            if (peek.oversized()) {
                RateLimitSupport.writeTooLarge(response); // fail safe: an oversized body must not dodge the account limit
                return;
            }
            if (authClass == RateLimitClass.LOGIN_IP && peek.emailHash() != null) {
                RateLimitService.Result a = service.check(RateLimitClass.LOGIN_ACCOUNT, peek.emailHash());
                if (!a.allowed()) {
                    reject(response, RateLimitClass.LOGIN_ACCOUNT, ip, path, a);
                    return;
                }
            }
        }
        chain.doFilter(downstream, response);
    }

    private void reject(HttpServletResponse response, RateLimitClass cls, String ip, String path,
                        RateLimitService.Result r) throws IOException {
        long now = System.currentTimeMillis();
        long last = lastRejectLog.get();
        if (now - last >= 10_000 && lastRejectLog.compareAndSet(last, now)) { // throttled: floods must not flood the log
            log.warn("Rate limit {} class={} ip={} path={}", r.unavailable() ? "unavailable" : "exceeded",
                    cls.key(), ip, path);
        }
        RateLimitSupport.writeRejection(response, r);
    }
}
