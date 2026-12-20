package ai.careerpilot.security.ratelimit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Public entry points for {@code ai.careerpilot.security.RateLimitFilter} into package-private helpers. */
public final class RateLimitSupport {

    private static final int MAX_LOGIN_BODY = 8 * 1024;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private RateLimitSupport() {
    }

    /** @param request the request to pass downstream (body replayed); @param emailHash null if no usable email. */
    public record Peek(HttpServletRequest request, String emailHash, boolean oversized) {
        Peek(HttpServletRequest request, String emailHash) {
            this(request, emailHash, false);
        }
    }

    /**
     * Peeks the login body (bounded) and returns a stable hash of the lower-cased email. Only the hash
     * is used as a key or logged, so no email reaches Redis or logs. Any problem yields a null hash
     * (the per-IP limit still applies) and the body is always replayed intact.
     */
    public static Peek peekLoginEmailHash(HttpServletRequest request) throws IOException {
        CachedBodyRequest wrapped = new CachedBodyRequest(request, MAX_LOGIN_BODY);
        byte[] body = wrapped.peeked();
        if (body == null) {
            return new Peek(wrapped, null, true); // over the cap: caller must reject, never skip the account limit
        }
        if (body.length == 0 || body.length == 0) {
            return new Peek(wrapped, null);
        }
        try {
            JsonNode n = MAPPER.readTree(body);
            JsonNode e = n == null ? null : n.get("email");
            if (e == null || !e.isTextual() || e.asText().isBlank() || e.asText().length() > 320) {
                return new Peek(wrapped, null);
            }
            return new Peek(wrapped, hash(e.asText().trim().toLowerCase(java.util.Locale.ROOT)));
        } catch (IOException | RuntimeException ex) {
            return new Peek(wrapped, null);
        }
    }

    public static void writeTooLarge(HttpServletResponse response) throws IOException {
        response.setStatus(413);
        response.setContentType("application/json");
        response.getWriter().write("{\"status\":413,\"error\":\"Payload Too Large\",\"message\":\"Request body too large\"}");
    }

    public static void writeRejection(HttpServletResponse response, RateLimitService.Result r) throws IOException {
        RateLimitResponses.write(response, r);
    }

    static String hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
