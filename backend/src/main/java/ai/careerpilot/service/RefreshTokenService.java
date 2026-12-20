package ai.careerpilot.service;

import ai.careerpilot.domain.RefreshToken;
import ai.careerpilot.domain.User;
import ai.careerpilot.repo.RefreshTokenRepository;
import ai.careerpilot.repo.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Opaque, rotating refresh tokens. See docs/android-readiness-audit/JWT_SESSION_LIFECYCLE.md.
 *
 * <ul>
 *   <li>Raw token = 256 bits from {@link SecureRandom}, Base64URL. Only its SHA-256 hex is stored.</li>
 *   <li>Every successful {@link #rotate} supersedes the presented token (single use).</li>
 *   <li>The whole check-and-rotate runs in one transaction under a row lock
 *       ({@code SELECT ... FOR UPDATE}), so two simultaneous refreshes with the same token are
 *       serialised: the loser then sees the token as already rotated.</li>
 *   <li>Replaying a rotated token after {@code graceSeconds} revokes the whole family
 *       ({@code REUSE_DETECTED}); inside the window it is just rejected.</li>
 *   <li>Family lifetime is ABSOLUTE: a rotated child inherits its parent's {@code expiresAt}.</li>
 * </ul>
 *
 * Outcomes are returned, not thrown, on purpose: throwing inside the transaction would roll back
 * the family revocation that a reuse detection must persist.
 */
@Service
public class RefreshTokenService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RefreshTokenService.class);

    public enum Status { ROTATED, INVALID, REUSE_WITHIN_GRACE, REUSE_DETECTED, USER_INACTIVE }

    /** {@code rawToken}/{@code user} are set only for ROTATED; {@code userId} when known. */
    public record Outcome(Status status, String rawToken, User user, UUID userId) {
        static Outcome of(Status s, UUID userId) { return new Outcome(s, null, null, userId); }
    }

    public static final String REASON_LOGOUT = "LOGOUT";
    public static final String REASON_LOGOUT_ALL = "LOGOUT_ALL";
    public static final String REASON_REUSE = "REUSE_DETECTED";
    public static final String REASON_USER_INACTIVE = "USER_INACTIVE";
    /** Hook for the (out-of-scope) password reset/change flows. */
    public static final String REASON_PASSWORD_CHANGE = "PASSWORD_CHANGE";

    private static final int MAX_TOKEN_LENGTH = 256;

    private final RefreshTokenRepository repo;
    private final UserRepository users;
    private final TransactionOperations tx;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final long ttlDays;
    private final long graceSeconds;
    private final long retentionDays;

    @Autowired
    public RefreshTokenService(RefreshTokenRepository repo, UserRepository users, TransactionOperations tx,
                               @Value("${security.jwt.refresh-token-ttl-days:30}") long ttlDays,
                               @Value("${security.jwt.refresh-reuse-grace-seconds:5}") long graceSeconds,
                               @Value("${security.jwt.refresh-cleanup-retention-days:7}") long retentionDays) {
        this(repo, users, tx, Clock.systemUTC(), ttlDays, graceSeconds, retentionDays);
    }

    RefreshTokenService(RefreshTokenRepository repo, UserRepository users, TransactionOperations tx, Clock clock,
                        long ttlDays, long graceSeconds, long retentionDays) {
        this.repo = repo;
        this.users = users;
        this.tx = tx;
        this.clock = clock;
        this.ttlDays = ttlDays;
        this.graceSeconds = graceSeconds;
        this.retentionDays = retentionDays;
    }

    /** Starts a new session family (login/register). Returns the raw token — shown once, never stored. */
    @Transactional
    public String issueNewFamily(User user, String userAgent) {
        Instant now = clock.instant();
        String raw = newRawToken();
        repo.save(RefreshToken.builder()
                .userId(user.getId())
                .tokenHash(hash(raw))
                .familyId(UUID.randomUUID())
                .expiresAt(now.plus(Duration.ofDays(ttlDays)))
                .userAgent(truncate(userAgent, 255))
                .build());
        return raw;
    }

    public Outcome rotate(String rawToken, String userAgent) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > MAX_TOKEN_LENGTH) {
            return Outcome.of(Status.INVALID, null);
        }
        String h = hash(rawToken);
        Outcome out = tx.execute(status -> rotateLocked(h, userAgent));
        return out != null ? out : Outcome.of(Status.INVALID, null);
    }

    private Outcome rotateLocked(String hash, String userAgent) {
        Optional<RefreshToken> found = repo.findByTokenHashForUpdate(hash);
        if (found.isEmpty()) return Outcome.of(Status.INVALID, null);
        RefreshToken t = found.get();
        Instant now = clock.instant();

        if (t.isRevoked() || !t.getExpiresAt().isAfter(now)) {
            return Outcome.of(Status.INVALID, t.getUserId());
        }
        if (t.getRotatedAt() != null) {
            if (now.isBefore(t.getRotatedAt().plusSeconds(graceSeconds))) {
                return Outcome.of(Status.REUSE_WITHIN_GRACE, t.getUserId());
            }
            repo.revokeFamily(t.getFamilyId(), now, REASON_REUSE);
            // Always logged (AuditService is a no-op unless SECURITY_AUDIT_ENABLED). No token material.
            log.warn("SECURITY refresh-token reuse detected; family revoked userId={} familyId={}",
                    t.getUserId(), t.getFamilyId());
            return Outcome.of(Status.REUSE_DETECTED, t.getUserId());
        }
        Optional<User> user = users.findById(t.getUserId());
        if (user.isEmpty() || !"ACTIVE".equals(user.get().getStatus())) {
            repo.revokeFamily(t.getFamilyId(), now, REASON_USER_INACTIVE);
            log.warn("SECURITY refresh denied, user inactive; family revoked userId={} familyId={}",
                    t.getUserId(), t.getFamilyId());
            return Outcome.of(Status.USER_INACTIVE, t.getUserId());
        }

        String raw = newRawToken();
        RefreshToken child = repo.save(RefreshToken.builder()
                .userId(t.getUserId())
                .tokenHash(hash(raw))
                .familyId(t.getFamilyId())
                .parentId(t.getId())
                .expiresAt(t.getExpiresAt())          // absolute family expiry, not sliding
                .userAgent(truncate(userAgent, 255))
                .deviceLabel(t.getDeviceLabel())
                .build());
        t.setRotatedAt(now);
        t.setLastUsedAt(now);
        t.setReplacedById(child.getId());
        repo.save(t);
        return new Outcome(Status.ROTATED, raw, user.get(), t.getUserId());
    }

    /** Revokes the family of the presented token. Idempotent; returns the owner if the token was known. */
    @Transactional
    public Optional<UUID> logout(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > MAX_TOKEN_LENGTH) return Optional.empty();
        Optional<RefreshToken> t = repo.findByTokenHash(hash(rawToken));
        t.ifPresent(x -> repo.revokeFamily(x.getFamilyId(), clock.instant(), REASON_LOGOUT));
        return t.map(RefreshToken::getUserId);
    }

    /**
     * Revokes every session of a user. Also the hook for password reset/change (not built in Phase 1):
     * call with {@link #REASON_PASSWORD_CHANGE}.
     */
    @Transactional
    public int revokeAllForUser(UUID userId, String reason) {
        int n = repo.revokeAllForUser(userId, clock.instant(), reason);
        log.warn("SECURITY all refresh sessions revoked userId={} reason={} rows={}", userId, reason, n);
        return n;
    }

    /** Purges rows expired or revoked longer ago than the retention window. */
    @Transactional
    public int cleanup() {
        return repo.deleteStale(clock.instant().minus(Duration.ofDays(retentionDays)));
    }

    static String newRawTokenWith(SecureRandom r) {
        byte[] b = new byte[32];
        r.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private String newRawToken() { return newRawTokenWith(random); }

    static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String truncate(String s, int max) {
        return s == null ? null : (s.length() <= max ? s : s.substring(0, max));
    }
}
