package ai.careerpilot.security.ratelimit;

import ai.careerpilot.security.AuthenticatedUser;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Per-user limiting AFTER authentication. {@link ai.careerpilot.security.RateLimitFilter} must sit
 * before JwtAuthFilter, so it cannot know the user; this interceptor runs inside the DispatcherServlet
 * where the SecurityContext is populated. Registered via {@link RateLimitWebConfig} (no SecurityConfig
 * edit). Applies the AI class to expensive endpoints and the general per-user class to everything
 * authenticated. Async/error dispatches are skipped so SSE completion is never re-counted or broken.
 */
@Component
public class UserRateLimitInterceptor implements HandlerInterceptor {

    private final RateLimitService service;

    public UserRateLimitInterceptor(RateLimitService service) {
        this.service = service;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (!service.isEnabled() || request.getDispatcherType() != DispatcherType.REQUEST) {
            return true;
        }
        String method = request.getMethod();
        String path = RateLimitPaths.path(request);
        if (RateLimitPaths.exempt(method, path) || RateLimitPaths.isAuthPath(path)) {
            return true;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUser user) || user.userId() == null) {
            return true; // unauthenticated traffic is governed by the IP limiter in RateLimitFilter
        }
        String subject = user.userId().toString();
        if (RateLimitPaths.isAiEndpoint(method, path)) {
            RateLimitService.Result r = service.check(RateLimitClass.AI, subject);
            if (!r.allowed()) {
                RateLimitResponses.write(response, r);
                return false;
            }
        }
        RateLimitService.Result r = service.check(RateLimitClass.GENERAL_USER, subject);
        if (!r.allowed()) {
            RateLimitResponses.write(response, r);
            return false;
        }
        return true;
    }
}
