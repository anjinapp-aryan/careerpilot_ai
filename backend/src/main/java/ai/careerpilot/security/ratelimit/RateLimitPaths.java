package ai.careerpilot.security.ratelimit;

import org.springframework.util.AntPathMatcher;

import java.util.List;

/** Maps (method, path) onto rate-limit classes. Pure, no state. */
public final class RateLimitPaths {

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    /** Expensive, LLM-backed POST endpoints that get the tighter per-user AI limit. */
    private static final List<String> AI_POST_PATTERNS = List.of(
            "/api/copilot/stream",
            "/api/workflows/run",
            "/api/workflows/*/resume",
            "/api/skill-gap/*/run",
            "/api/resumes/*/analyze",
            "/api/resumes/*/reanalyze",
            "/api/**/analyze");

    private RateLimitPaths() {
    }

    /**
     * Path used for ALL rate-limit classification. Deliberately independent of forwarded headers:
     * Spring's ForwardedHeaderFilter rewrites getRequestURI()/getContextPath() from a client-controllable
     * X-Forwarded-Prefix, which would let a caller pick its own rate-limit class. Uses servletPath+pathInfo
     * when present (container-computed), else requestURI minus the (possibly forwarded) context path.
     * Trailing slashes, duplicate slashes and ;path-params are normalised away.
     */
    public static String path(jakarta.servlet.http.HttpServletRequest request) {
        String sp = request.getServletPath();
        String raw;
        if (sp != null && !sp.isEmpty()) {
            String pi = request.getPathInfo();
            raw = pi == null ? sp : sp + pi;
        } else {
            raw = request.getRequestURI();
            String ctx = request.getContextPath();
            if (raw != null && ctx != null && !ctx.isEmpty() && raw.startsWith(ctx)) {
                raw = raw.substring(ctx.length());
            }
        }
        return normalize(raw);
    }

    static String normalize(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "/";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (String seg : raw.split("/")) {
            if (seg.isEmpty()) {
                continue;
            }
            int semi = seg.indexOf(';');
            if (semi >= 0) {
                seg = seg.substring(0, semi);
            }
            if (!seg.isEmpty()) {
                sb.append('/').append(seg);
            }
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }

    /** Health probe and the (still public) diagnostics surface are never limited. */
    public static boolean exempt(String method, String path) {
        return "OPTIONS".equalsIgnoreCase(method)
                || path.equals("/actuator/health") || path.startsWith("/actuator/health/")
                || path.equals("/api/diagnostics") || path.startsWith("/api/diagnostics/");
    }

    public static boolean isAuthPath(String path) {
        return path.startsWith("/api/auth/") || path.equals("/api/auth");
    }

    /** Pre-authentication class for an auth path, or null for non-auth paths. */
    public static RateLimitClass authClass(String method, String path) {
        if (!isAuthPath(path)) {
            return null;
        }
        boolean post = "POST".equalsIgnoreCase(method);
        if (post && path.equals("/api/auth/login")) {
            return RateLimitClass.LOGIN_IP;
        }
        if (post && path.equals("/api/auth/register")) {
            return RateLimitClass.REGISTER;
        }
        if (post && path.equals("/api/auth/refresh")) {
            return RateLimitClass.REFRESH;
        }
        return RateLimitClass.AUTH_OTHER; // incl. logout and any future auth route
    }

    public static boolean isAiEndpoint(String method, String path) {
        if (!"POST".equalsIgnoreCase(method)) {
            return false;
        }
        for (String p : AI_POST_PATTERNS) {
            if (MATCHER.match(p, path)) {
                return true;
            }
        }
        return false;
    }
}
