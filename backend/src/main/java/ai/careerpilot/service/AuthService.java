package ai.careerpilot.service;

import ai.careerpilot.api.dto.AuthDtos.AuthResponse;
import ai.careerpilot.api.dto.AuthDtos.LoginRequest;
import ai.careerpilot.api.dto.AuthDtos.RegisterRequest;
import ai.careerpilot.domain.Organization;
import ai.careerpilot.domain.Subscription;
import ai.careerpilot.domain.User;
import ai.careerpilot.repo.OrganizationRepository;
import ai.careerpilot.repo.SubscriptionRepository;
import ai.careerpilot.repo.UserRepository;
import ai.careerpilot.security.JwtService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@Service
public class AuthService {

    private final UserRepository users;
    private final OrganizationRepository orgs;
    private final SubscriptionRepository subs;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final RefreshTokenService refreshTokens;
    private final long accessTtlMinutes;

    public AuthService(UserRepository users, OrganizationRepository orgs, SubscriptionRepository subs,
                       PasswordEncoder encoder, JwtService jwt, RefreshTokenService refreshTokens,
                       @Value("${security.jwt.access-token-ttl-minutes}") long accessTtlMinutes) {
        this.users = users;
        this.orgs = orgs;
        this.subs = subs;
        this.encoder = encoder;
        this.jwt = jwt;
        this.refreshTokens = refreshTokens;
        this.accessTtlMinutes = accessTtlMinutes;
    }

    public AuthResponse register(RegisterRequest req) { return register(req, null); }

    @Transactional
    public AuthResponse register(RegisterRequest req, String userAgent) {
        if (users.existsByEmail(req.email().toLowerCase(Locale.ROOT))) {
            throw new ResponseStatusException(CONFLICT, "Email already registered");
        }
        String slug = slugify(req.organizationName());
        Organization org = orgs.save(Organization.builder()
                .name(req.organizationName()).slug(uniqueSlug(slug)).plan("FREE").build());

        subs.save(Subscription.builder()
                .orgId(org.getId()).plan("FREE").status("ACTIVE").seats(1)
                .currentPeriodStart(Instant.now())
                .currentPeriodEnd(Instant.now().plus(365, ChronoUnit.DAYS))
                .build());

        User u = users.save(User.builder()
                .orgId(org.getId())
                .email(req.email().toLowerCase(Locale.ROOT))
                .passwordHash(encoder.encode(req.password()))
                .fullName(req.fullName())
                .role("USER")
                .status("ACTIVE")
                .emailVerified(false)
                .build());

        return token(u, userAgent);
    }

    public AuthResponse login(LoginRequest req) { return login(req, null); }

    @Transactional
    public AuthResponse login(LoginRequest req, String userAgent) {
        User u = users.findByEmail(req.email().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ResponseStatusException(UNAUTHORIZED, "Invalid credentials"));
        if (!encoder.matches(req.password(), u.getPasswordHash())) {
            throw new ResponseStatusException(UNAUTHORIZED, "Invalid credentials");
        }
        if (!"ACTIVE".equals(u.getStatus())) {
            // Same generic 401 as a bad password (no account-state oracle); real reason only in the audit cause.
            throw new ResponseStatusException(UNAUTHORIZED, "Invalid credentials",
                    new IllegalStateException("account_not_active"));
        }
        u.setLastLoginAt(Instant.now());
        return token(u, userAgent);
    }

    /** Result of a refresh attempt; {@code response} is non-null only when {@code outcome.status()==ROTATED}. */
    public record RefreshResult(AuthResponse response, RefreshTokenService.Outcome outcome) {}

    /** Rotates the refresh token and mints a fresh access token. Callers map a null response to a generic 401. */
    public RefreshResult refresh(String rawRefreshToken, String userAgent) {
        RefreshTokenService.Outcome o = refreshTokens.rotate(rawRefreshToken, userAgent);
        if (o.status() != RefreshTokenService.Status.ROTATED) return new RefreshResult(null, o);
        User u = o.user();
        String access = jwt.issueAccessToken(u.getId(), u.getOrgId(), u.getEmail(), u.getRole());
        return new RefreshResult(new AuthResponse(access, "Bearer", accessTtlMinutes, u.getId(), u.getOrgId(),
                u.getEmail(), u.getRole(), u.getFullName(), o.rawToken()), o);
    }

    /** Revokes the session family of this refresh token; idempotent, returns owner if the token was known. */
    public java.util.Optional<java.util.UUID> logout(String rawRefreshToken) {
        return refreshTokens.logout(rawRefreshToken);
    }

    public int logoutAll(java.util.UUID userId) {
        return refreshTokens.revokeAllForUser(userId, RefreshTokenService.REASON_LOGOUT_ALL);
    }

    private AuthResponse token(User u, String userAgent) {
        String access = jwt.issueAccessToken(u.getId(), u.getOrgId(), u.getEmail(), u.getRole());
        String refresh = refreshTokens.issueNewFamily(u, userAgent);
        return new AuthResponse(access, "Bearer", accessTtlMinutes, u.getId(), u.getOrgId(),
                u.getEmail(), u.getRole(), u.getFullName(), refresh);
    }

    private String slugify(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    private String uniqueSlug(String base) {
        String slug = base;
        int n = 1;
        while (orgs.findBySlug(slug).isPresent()) {
            slug = base + "-" + n++;
        }
        return slug;
    }
}
