package ai.careerpilot.service;

import ai.careerpilot.domain.RefreshToken;
import ai.careerpilot.domain.User;
import ai.careerpilot.repo.RefreshTokenRepository;
import ai.careerpilot.repo.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static ai.careerpilot.service.RefreshTokenService.Status.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * State-machine tests for refresh-token rotation against an in-memory fake of the repository.
 *
 * What the fake models: row-level exclusive locking for findByTokenHashForUpdate, held until the
 * surrounding "transaction" (the fake TransactionOperations) finishes — i.e. SELECT ... FOR UPDATE
 * semantics. What it does NOT model: real Postgres isolation/MVCC, commit visibility, rollback,
 * Hibernate flushing, or the actual JPQL in RefreshTokenRepository. Those need a real database
 * (Testcontainers is unavailable here) — see docs/android-readiness-audit/DATABASE_MIGRATION_AND_ROLLBACK.md.
 */
class RefreshTokenServiceTest {

    static class MutableClock extends Clock {
        volatile Instant now = Instant.parse("2026-01-01T00:00:00Z");
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId z) { return this; }
        public Instant instant() { return now; }
        void advance(Duration d) { now = now.plus(d); }
    }

    final Map<UUID, RefreshToken> rows = new ConcurrentHashMap<>();
    final Map<UUID, ReentrantLock> rowLocks = new ConcurrentHashMap<>();
    final ThreadLocal<List<ReentrantLock>> held = ThreadLocal.withInitial(ArrayList::new);
    final MutableClock clock = new MutableClock();
    final RefreshTokenRepository repo = mock(RefreshTokenRepository.class);
    final UserRepository users = mock(UserRepository.class);
    final TransactionOperations tx = new TransactionOperations() {
        @Override public <T> T execute(TransactionCallback<T> action) {
            try { return action.doInTransaction(mock(TransactionStatus.class)); }
            finally { held.get().forEach(ReentrantLock::unlock); held.get().clear(); }
        }
    };
    RefreshTokenService svc;
    User user;

    @BeforeEach
    void setUp() {
        user = User.builder().id(UUID.randomUUID()).orgId(UUID.randomUUID()).email("a@b.com")
                .role("USER").status("ACTIVE").fullName("A").build();
        when(users.findById(user.getId())).thenAnswer(i -> Optional.ofNullable(user));

        when(repo.save(any(RefreshToken.class))).thenAnswer(i -> {
            RefreshToken t = i.getArgument(0);
            if (t.getId() == null) t.setId(UUID.randomUUID());
            rows.put(t.getId(), t);
            return t;
        });
        when(repo.findByTokenHash(anyString())).thenAnswer(i -> byHash(i.getArgument(0)));
        when(repo.findByTokenHashForUpdate(anyString())).thenAnswer(i -> {
            Optional<RefreshToken> t = byHash(i.getArgument(0));
            t.ifPresent(x -> {
                ReentrantLock l = rowLocks.computeIfAbsent(x.getId(), k -> new ReentrantLock());
                l.lock();
                held.get().add(l);
            });
            return t;
        });
        when(repo.revokeFamily(any(), any(), anyString())).thenAnswer(i -> revoke(
                t -> t.getFamilyId().equals(i.getArgument(0)), i.getArgument(1), i.getArgument(2)));
        when(repo.revokeAllForUser(any(), any(), anyString())).thenAnswer(i -> revoke(
                t -> t.getUserId().equals(i.getArgument(0)), i.getArgument(1), i.getArgument(2)));
        when(repo.deleteStale(any())).thenReturn(0);

        svc = new RefreshTokenService(repo, users, tx, clock, 30, 5, 7);
    }

    Optional<RefreshToken> byHash(String h) {
        return rows.values().stream().filter(t -> t.getTokenHash().equals(h)).findFirst();
    }

    int revoke(java.util.function.Predicate<RefreshToken> p, Instant now, String reason) {
        int n = 0;
        for (RefreshToken t : rows.values()) {
            if (p.test(t) && !t.isRevoked()) { t.setRevoked(true); t.setRevokedAt(now); t.setRevokedReason(reason); n++; }
        }
        return n;
    }

    RefreshToken row(String raw) { return byHash(RefreshTokenService.hash(raw)).orElseThrow(); }

    @Test
    void issueStoresOnlyTheHashNeverTheRawToken() {
        String raw = svc.issueNewFamily(user, "UA/1.0");
        assertThat(raw).hasSize(43).matches("[A-Za-z0-9_-]+");   // 256 bits, Base64URL, no padding
        assertThat(rows).hasSize(1);
        RefreshToken t = rows.values().iterator().next();
        assertThat(t.getTokenHash()).isEqualTo(RefreshTokenService.hash(raw)).hasSize(64).isNotEqualTo(raw);
        assertThat(t.toString()).doesNotContain(raw);
        assertThat(t.getFamilyId()).isNotNull();
        assertThat(t.getExpiresAt()).isEqualTo(clock.now.plus(Duration.ofDays(30)));
        assertThat(t.getUserAgent()).isEqualTo("UA/1.0");
    }

    @Test
    void tokensAreUnique() {
        assertThat(svc.issueNewFamily(user, null)).isNotEqualTo(svc.issueNewFamily(user, null));
    }

    @Test
    void rotateIssuesNewTokenSupersedesOldAndKeepsAbsoluteExpiry() {
        String first = svc.issueNewFamily(user, null);
        Instant familyExpiry = row(first).getExpiresAt();
        clock.advance(Duration.ofDays(10));

        var o = svc.rotate(first, "UA/2");
        assertThat(o.status()).isEqualTo(ROTATED);
        assertThat(o.rawToken()).isNotEqualTo(first);
        assertThat(o.user()).isSameAs(user);

        RefreshToken old = row(first), child = row(o.rawToken());
        assertThat(old.getRotatedAt()).isEqualTo(clock.now);
        assertThat(old.getReplacedById()).isEqualTo(child.getId());
        assertThat(child.getParentId()).isEqualTo(old.getId());
        assertThat(child.getFamilyId()).isEqualTo(old.getFamilyId());
        assertThat(child.getExpiresAt()).isEqualTo(familyExpiry);   // absolute, not sliding
        assertThat(child.isRevoked()).isFalse();
    }

    @Test
    void chainOfRotationsWorksAndFamilyExpiresAtOriginalDeadline() {
        String t = svc.issueNewFamily(user, null);
        for (int i = 0; i < 5; i++) {
            clock.advance(Duration.ofMinutes(10));
            var o = svc.rotate(t, null);
            assertThat(o.status()).isEqualTo(ROTATED);
            t = o.rawToken();
        }
        clock.advance(Duration.ofDays(31));
        assertThat(svc.rotate(t, null).status()).isEqualTo(INVALID);
    }

    @Test
    void reuseBeyondGraceRevokesWholeFamily() {
        String first = svc.issueNewFamily(user, null);
        String second = svc.rotate(first, null).rawToken();
        String third = svc.rotate(second, null).rawToken();
        clock.advance(Duration.ofSeconds(6));

        var o = svc.rotate(first, null);                       // attacker replays the stolen, old token
        assertThat(o.status()).isEqualTo(REUSE_DETECTED);
        assertThat(o.userId()).isEqualTo(user.getId());
        assertThat(rows.values()).allMatch(RefreshToken::isRevoked);
        assertThat(rows.values()).allMatch(t -> RefreshTokenService.REASON_REUSE.equals(t.getRevokedReason()));
        // The legitimate holder of the newest token is cut off too.
        assertThat(svc.rotate(third, null).status()).isEqualTo(INVALID);
    }

    @Test
    void reuseWithinGraceIsRejectedWithoutRevokingFamily() {
        String first = svc.issueNewFamily(user, null);
        String second = svc.rotate(first, null).rawToken();
        clock.advance(Duration.ofSeconds(2));

        assertThat(svc.rotate(first, null).status()).isEqualTo(REUSE_WITHIN_GRACE);
        assertThat(rows.values()).noneMatch(RefreshToken::isRevoked);
        assertThat(svc.rotate(second, null).status()).isEqualTo(ROTATED);   // the real client carries on
    }

    @Test
    void graceBoundaryIsInclusiveOfFiveSecondsExclusiveAfter() {
        String first = svc.issueNewFamily(user, null);
        svc.rotate(first, null);
        clock.advance(Duration.ofSeconds(5));                  // exactly at rotatedAt+grace → no longer "before"
        assertThat(svc.rotate(first, null).status()).isEqualTo(REUSE_DETECTED);
    }

    @Test
    void expiredTokenIsInvalidAndDoesNotRevokeAnything() {
        String t = svc.issueNewFamily(user, null);
        clock.advance(Duration.ofDays(30));
        assertThat(svc.rotate(t, null).status()).isEqualTo(INVALID);
        assertThat(row(t).isRevoked()).isFalse();
    }

    @Test
    void revokedAndUnknownAndMalformedTokensAreInvalid() {
        String t = svc.issueNewFamily(user, null);
        svc.logout(t);
        assertThat(svc.rotate(t, null).status()).isEqualTo(INVALID);
        assertThat(svc.rotate("not-a-real-token", null).status()).isEqualTo(INVALID);
        assertThat(svc.rotate("", null).status()).isEqualTo(INVALID);
        assertThat(svc.rotate(null, null).status()).isEqualTo(INVALID);
        assertThat(svc.rotate("x".repeat(5000), null).status()).isEqualTo(INVALID);
    }

    @Test
    void disabledUserCannotRefreshAndFamilyIsRevoked() {
        String t = svc.issueNewFamily(user, null);
        user.setStatus("SUSPENDED");
        assertThat(svc.rotate(t, null).status()).isEqualTo(USER_INACTIVE);
        assertThat(row(t).isRevoked()).isTrue();
        assertThat(row(t).getRevokedReason()).isEqualTo(RefreshTokenService.REASON_USER_INACTIVE);
    }

    @Test
    void missingUserCannotRefresh() {
        String t = svc.issueNewFamily(user, null);
        when(users.findById(user.getId())).thenReturn(Optional.empty());
        assertThat(svc.rotate(t, null).status()).isEqualTo(USER_INACTIVE);
    }

    @Test
    void logoutRevokesFamilyIncludingRotatedAncestorsAndIsIdempotent() {
        String first = svc.issueNewFamily(user, null);
        String second = svc.rotate(first, null).rawToken();

        assertThat(svc.logout(second)).contains(user.getId());
        assertThat(rows.values()).allMatch(RefreshToken::isRevoked);
        assertThat(svc.logout(second)).contains(user.getId());   // second call: still fine
        assertThat(svc.logout("unknown")).isEmpty();             // unknown: no exception, no info
        assertThat(svc.logout(null)).isEmpty();
        assertThat(svc.rotate(second, null).status()).isEqualTo(INVALID);
    }

    @Test
    void logoutOnlyAffectsThatFamily() {
        String a = svc.issueNewFamily(user, null);
        String b = svc.issueNewFamily(user, null);              // second device
        svc.logout(a);
        assertThat(svc.rotate(b, null).status()).isEqualTo(ROTATED);
    }

    @Test
    void logoutAllRevokesEverySessionOfThatUserOnly() {
        User other = User.builder().id(UUID.randomUUID()).orgId(UUID.randomUUID()).email("o@b.com")
                .role("USER").status("ACTIVE").build();
        String a = svc.issueNewFamily(user, null);
        String b = svc.issueNewFamily(user, null);
        String o = svc.issueNewFamily(other, null);
        when(users.findById(other.getId())).thenReturn(Optional.of(other));

        assertThat(svc.revokeAllForUser(user.getId(), RefreshTokenService.REASON_LOGOUT_ALL)).isEqualTo(2);
        assertThat(svc.rotate(a, null).status()).isEqualTo(INVALID);
        assertThat(svc.rotate(b, null).status()).isEqualTo(INVALID);
        assertThat(svc.rotate(o, null).status()).isEqualTo(ROTATED);
    }

    @Test
    void cleanupDeletesBeforeRetentionCutoff() {
        svc.cleanup();
        verify(repo).deleteStale(clock.now.minus(Duration.ofDays(7)));
    }

    /**
     * 16 threads present the SAME token simultaneously. With row-lock semantics exactly one may win;
     * the others must see it as already rotated. (Covers our logic under the lock; does not prove
     * Postgres/Hibernate actually apply the lock — that needs an integration test with a real DB.)
     */
    @Test
    void concurrentRefreshWithSameTokenYieldsExactlyOneWinner() throws Exception {
        String t = svc.issueNewFamily(user, null);
        int n = 16;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<RefreshTokenService.Outcome>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            fs.add(pool.submit(() -> { start.await(); return svc.rotate(t, null); }));
        }
        start.countDown();
        AtomicInteger rotated = new AtomicInteger(), grace = new AtomicInteger();
        for (var f : fs) {
            var o = f.get(10, TimeUnit.SECONDS);
            if (o.status() == ROTATED) rotated.incrementAndGet();
            else if (o.status() == REUSE_WITHIN_GRACE) grace.incrementAndGet();
        }
        pool.shutdownNow();
        assertThat(rotated.get()).isEqualTo(1);
        assertThat(grace.get()).isEqualTo(n - 1);
        assertThat(rows).hasSize(2);                           // original + exactly one child
        assertThat(rows.values()).noneMatch(RefreshToken::isRevoked);
    }
}
