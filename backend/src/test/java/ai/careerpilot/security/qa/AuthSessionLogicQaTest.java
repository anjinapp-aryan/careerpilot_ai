package ai.careerpilot.security.qa;

import ai.careerpilot.api.dto.AuthDtos.LoginRequest;
import ai.careerpilot.domain.RefreshToken;
import ai.careerpilot.domain.User;
import ai.careerpilot.repo.OrganizationRepository;
import ai.careerpilot.repo.RefreshTokenRepository;
import ai.careerpilot.repo.SubscriptionRepository;
import ai.careerpilot.repo.UserRepository;
import ai.careerpilot.security.JwtService;
import ai.careerpilot.security.ratelimit.RateLimitSupport;
import ai.careerpilot.service.AuthService;
import ai.careerpilot.service.RefreshTokenService;
import ai.careerpilot.service.RefreshTokenService.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** AGENT F (independent QA): refresh-token state machine (in-memory fake repo) + login status / account-limit gaps. */
class AuthSessionLogicQaTest {

    // ---------- in-memory RefreshTokenRepository ----------
    final Map<UUID, RefreshToken> rows = new LinkedHashMap<>();
    RefreshTokenRepository repo;
    UserRepository users;
    final User user = User.builder().id(UUID.randomUUID()).orgId(UUID.randomUUID()).email("a@b.c")
            .passwordHash("h").role("USER").status("ACTIVE").build();

    @BeforeEach
    void setUp() {
        repo = Mockito.mock(RefreshTokenRepository.class);
        users = Mockito.mock(UserRepository.class);
        when(users.findById(user.getId())).thenAnswer(i -> Optional.of(user));
        when(repo.save(any())).thenAnswer(i -> {
            RefreshToken t = i.getArgument(0);
            if (t.getId() == null) t.setId(UUID.randomUUID());
            rows.put(t.getId(), t);
            return t;
        });
        when(repo.findByTokenHashForUpdate(any())).thenAnswer(i -> rows.values().stream()
                .filter(t -> t.getTokenHash().equals(i.getArgument(0))).findFirst());
        when(repo.findByTokenHash(any())).thenAnswer(i -> rows.values().stream()
                .filter(t -> t.getTokenHash().equals(i.getArgument(0))).findFirst());
        when(repo.revokeFamily(any(), any(), any())).thenAnswer(i -> {
            int n = 0;
            for (RefreshToken t : rows.values()) if (t.getFamilyId().equals(i.getArgument(0)) && !t.isRevoked()) { t.setRevoked(true); n++; }
            return n;
        });
        when(repo.revokeAllForUser(any(), any(), any())).thenAnswer(i -> {
            int n = 0;
            for (RefreshToken t : rows.values()) if (t.getUserId().equals(i.getArgument(0)) && !t.isRevoked()) { t.setRevoked(true); n++; }
            return n;
        });
    }

    RefreshTokenService svc(long ttlDays, long graceSeconds) {
        return new RefreshTokenService(repo, users, TransactionOperations.withoutTransaction(), ttlDays, graceSeconds, 7);
    }

    @Test void storedValueIsHashNotRawToken() {
        RefreshTokenService s = svc(30, 5);
        String raw = s.issueNewFamily(user, "ua");
        assertThat(rows.values()).hasSize(1);
        String stored = rows.values().iterator().next().getTokenHash();
        assertThat(stored).isNotEqualTo(raw).hasSize(64);
        assertThat(raw).hasSize(43);   // 256 bit
    }

    @Test void rotationIsSingleUseChildInheritsAbsoluteExpiryAndReplayAfterGraceRevokesFamily() {
        RefreshTokenService s = svc(30, 0);            // grace 0 => immediate theft semantics
        String t0 = s.issueNewFamily(user, "ua");
        Instant exp0 = rows.values().iterator().next().getExpiresAt();
        var r1 = s.rotate(t0, "ua");
        assertThat(r1.status()).isEqualTo(Status.ROTATED);
        assertThat(rows.values()).extracting(RefreshToken::getExpiresAt).containsOnly(exp0);   // not sliding
        // attacker replays the stolen parent
        assertThat(s.rotate(t0, "evil").status()).isEqualTo(Status.REUSE_DETECTED);
        // legit child is now dead too
        assertThat(s.rotate(r1.rawToken(), "ua").status()).isEqualTo(Status.INVALID);
        assertThat(rows.values()).allMatch(RefreshToken::isRevoked);
    }

    @Test void replayInsideGraceIsRejectedButDoesNotKillTheLegitimateChild() {
        RefreshTokenService s = svc(30, 3600);
        String t0 = s.issueNewFamily(user, "ua");
        var r1 = s.rotate(t0, "ua");
        assertThat(s.rotate(t0, "evil").status()).isEqualTo(Status.REUSE_WITHIN_GRACE);
        assertThat(s.rotate(t0, "evil").rawToken()).isNull();           // attacker never receives a token during grace
        assertThat(s.rotate(r1.rawToken(), "ua").status()).isEqualTo(Status.ROTATED);
    }

    @Test void expiredAndRevokedTokensAreInvalid() {
        RefreshTokenService expired = svc(0, 5);
        String t = expired.issueNewFamily(user, "ua");
        assertThat(expired.rotate(t, "ua").status()).isEqualTo(Status.INVALID);

        RefreshTokenService s = svc(30, 5);
        String t2 = s.issueNewFamily(user, "ua");
        s.logout(t2);
        assertThat(s.rotate(t2, "ua").status()).isEqualTo(Status.INVALID);
    }

    @Test void inactiveUserFamilyIsRevokedOnRefresh() {
        RefreshTokenService s = svc(30, 5);
        String t = s.issueNewFamily(user, "ua");
        user.setStatus("SUSPENDED");
        assertThat(s.rotate(t, "ua").status()).isEqualTo(Status.USER_INACTIVE);
        assertThat(rows.values()).allMatch(RefreshToken::isRevoked);
        user.setStatus("ACTIVE");
    }

    @Test void oversizedBlankAndJwtShapedTokensNeverReachTheRepository() {
        RefreshTokenService s = svc(30, 5);
        for (String bad : new String[]{null, "", "   ", "x".repeat(257), "eyJ" + "a".repeat(300) + ".b.c"}) {
            assertThat(s.rotate(bad, "ua").status()).isEqualTo(Status.INVALID);
            assertThat(s.logout(bad)).isEmpty();
        }
        verify(repo, never()).findByTokenHashForUpdate(any());
        verify(repo, never()).findByTokenHash(any());
    }

    @Test void logoutIsIdempotentAndRevokesWholeFamily() {
        RefreshTokenService s = svc(30, 5);
        String t0 = s.issueNewFamily(user, "ua");
        var r1 = s.rotate(t0, "ua");
        assertThat(s.logout(r1.rawToken())).contains(user.getId());
        assertThat(s.logout(r1.rawToken())).contains(user.getId());     // second call: still fine
        assertThat(s.logout("never-issued")).isEmpty();
        assertThat(s.rotate(r1.rawToken(), "ua").status()).isEqualTo(Status.INVALID);
    }

    // ---------- login ignores user status ----------
    /** A SUSPENDED user is rejected with the same generic 401 as a bad password and receives no tokens. */
    @Test void suspendedUserLoginIsNowRejected() {
        PasswordEncoder enc = Mockito.mock(PasswordEncoder.class);
        when(enc.matches(any(), any())).thenReturn(true);
        JwtService jwt = Mockito.mock(JwtService.class);
        when(jwt.issueAccessToken(any(), any(), any(), any())).thenReturn("AT");
        RefreshTokenService rts = Mockito.mock(RefreshTokenService.class);
        when(rts.issueNewFamily(any(), any())).thenReturn("RT");
        UserRepository ur = Mockito.mock(UserRepository.class);
        User suspended = User.builder().id(UUID.randomUUID()).orgId(UUID.randomUUID()).email("s@x.io")
                .passwordHash("h").role("USER").status("SUSPENDED").build();
        when(ur.findByEmail("s@x.io")).thenReturn(Optional.of(suspended));
        AuthService as = new AuthService(ur, Mockito.mock(OrganizationRepository.class), Mockito.mock(SubscriptionRepository.class),
                enc, jwt, rts, 15);
        assertThatThrownBy(() -> as.login(new LoginRequest("s@x.io", "pw"), "ua"))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(401);
                    assertThat(e.getReason()).isEqualTo("Invalid credentials");
                });
        Mockito.verify(rts, Mockito.never()).issueNewFamily(any(), any());
        Mockito.verify(jwt, Mockito.never()).issueAccessToken(any(), any(), any(), any());
    }

    // ---------- per-account login limit bypass ----------
    @Test void accountKeyIsDerivedForNormalBodyAndCaseInsensitive() throws Exception {
        String h1 = hashFor("{\"email\":\"Victim@Example.com\",\"password\":\"x\"}");
        String h2 = hashFor("{\"email\":\"victim@example.com\",\"password\":\"x\"}");
        assertThat(h1).isNotNull().isEqualTo(h2);
    }

    /** Bodies > 8 KiB yield no account key but are flagged oversized so RateLimitFilter rejects them (413). */
    @Test void paddedLoginBodyOver8KiBIsNowFlaggedOversizedForRejection() throws Exception {
        String padded = "{\"email\":\"victim@example.com\",\"password\":\"guess\",\"pad\":\"" + "A".repeat(9000) + "\"}";
        MockHttpServletRequest r = new MockHttpServletRequest("POST", "/api/auth/login");
        r.setContentType("application/json");
        r.setContent(padded.getBytes());
        var peek = RateLimitSupport.peekLoginEmailHash(r);
        assertThat(peek.emailHash()).isNull();
        assertThat(peek.oversized()).isTrue();
    }

    private String hashFor(String body) throws Exception {
        MockHttpServletRequest r = new MockHttpServletRequest("POST", "/api/auth/login");
        r.setContentType("application/json");
        r.setContent(body.getBytes());
        return RateLimitSupport.peekLoginEmailHash(r).emailHash();
    }
}
