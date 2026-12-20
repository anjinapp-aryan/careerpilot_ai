package ai.careerpilot.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Single place that decides who is a <b>platform administrator</b>.
 *
 * <p>Only the {@code ADMIN} role qualifies. {@code OWNER} is the legacy per-organisation owner role
 * (every pre-hardening registration got it) and is deliberately <b>not</b> a platform-admin role:
 * it grants nothing on platform-global endpoints. {@code USER} is the default for new registrations.
 *
 * <p>Use {@link #require(AuthenticatedUser)} at the top of any endpoint that is global or costly
 * (touches data/work shared across tenants, or calls external providers).
 */
public final class AdminGuard {

    public static final String ADMIN_ROLE = "ADMIN";
    private static final Logger log = LoggerFactory.getLogger(AdminGuard.class);

    private AdminGuard() {}

    public static boolean isAdmin(AuthenticatedUser user) {
        return user != null && ADMIN_ROLE.equals(user.role());
    }

    /** @throws ResponseStatusException 401 when unauthenticated, 403 when authenticated but not ADMIN */
    public static void require(AuthenticatedUser user) {
        if (user == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (!isAdmin(user)) {
            log.warn("ADMIN_DENIED user={} role={}", user.userId(), user.role());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
