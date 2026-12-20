package ai.careerpilot.security.ratelimit;

import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.time.Instant;

/** Writes 429/503 in the same JSON shape as RestAuthenticationEntryPoint. No internals leaked. */
final class RateLimitResponses {

    private RateLimitResponses() {
    }

    static void write(HttpServletResponse response, RateLimitService.Result r) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        int status = r.unavailable() ? 503 : 429;
        long retry = Math.max(1, r.retryAfterSeconds());
        response.setStatus(status);
        response.setHeader("Retry-After", Long.toString(retry));
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        String error = status == 429 ? "Too Many Requests" : "Service Unavailable";
        String message = status == 429
                ? "Too many requests. Please retry after " + retry + " seconds."
                : "Request temporarily unavailable. Please retry after " + retry + " seconds.";
        response.getWriter().write("{\"timestamp\":\"" + Instant.now() + "\",\"status\":" + status
                + ",\"error\":\"" + error + "\",\"message\":\"" + message + "\"}");
    }
}
