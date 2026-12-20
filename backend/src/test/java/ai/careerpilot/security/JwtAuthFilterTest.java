package ai.careerpilot.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class JwtAuthFilterTest {

    static final String SECRET = "unit-test-secret-unit-test-secret-0123456789";
    static final String AUD = "careerpilot-api";
    final SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
    JwtService jwt;
    JwtAuthFilter filter;
    final UUID uid = UUID.randomUUID(), oid = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        jwt = new JwtService();
        ReflectionTestUtils.setField(jwt, "secret", SECRET);
        ReflectionTestUtils.setField(jwt, "accessTtlMinutes", 15L);
        ReflectionTestUtils.setField(jwt, "audience", AUD);
        jwt.init();
        filter = new JwtAuthFilter(jwt);
        SecurityContextHolder.clearContext();
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    boolean authenticated(String token) throws Exception {
        var req = new MockHttpServletRequest();
        req.addHeader("Authorization", "Bearer " + token);
        filter.doFilter(req, new MockHttpServletResponse(), mock(FilterChain.class));
        return SecurityContextHolder.getContext().getAuthentication() != null;
    }

    /** A token that is valid in every respect unless the caller overrides one thing. */
    io.jsonwebtoken.JwtBuilder base() {
        Instant now = Instant.now();
        return Jwts.builder().subject(uid.toString()).issuer("careerpilot").audience().add(AUD).and()
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(300)))
                .claim("org", oid.toString()).claim("email", "a@b.com").claim("role", "USER");
    }

    @Test
    void validTokenAuthenticates() throws Exception {
        assertThat(authenticated(jwt.issueAccessToken(uid, oid, "a@b.com", "USER"))).isTrue();
        var p = (AuthenticatedUser) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        assertThat(p.userId()).isEqualTo(uid);
        assertThat(p.orgId()).isEqualTo(oid);
    }

    @Test
    void issuedTokenCarriesAudienceIssuerAndUniqueJti() {
        Claims c1 = jwt.parse(jwt.issueAccessToken(uid, oid, "a@b.com", "USER"));
        Claims c2 = jwt.parse(jwt.issueAccessToken(uid, oid, "a@b.com", "USER"));
        assertThat(c1.getIssuer()).isEqualTo("careerpilot");
        assertThat(c1.getAudience()).containsExactly(AUD);
        assertThat(c1.getId()).isNotBlank().isNotEqualTo(c2.getId());
        long ttl = c1.getExpiration().getTime() - c1.getIssuedAt().getTime();
        assertThat(ttl).isBetween(14 * 60_000L, 15 * 60_000L + 1000);
    }

    @Test
    void rejectsWrongSignature() throws Exception {
        SecretKey other = Keys.hmacShaKeyFor("another-secret-another-secret-0123456789".getBytes(StandardCharsets.UTF_8));
        assertThat(authenticated(base().signWith(other).compact())).isFalse();
    }

    @Test
    void rejectsTamperedPayload() throws Exception {
        String t = jwt.issueAccessToken(uid, oid, "a@b.com", "USER");
        String[] p = t.split("\\.");
        String forged = p[0] + "." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":\"x\",\"role\":\"ADMIN\"}".getBytes(StandardCharsets.UTF_8)) + "." + p[2];
        assertThat(authenticated(forged)).isFalse();
    }

    @Test
    void rejectsExpired() throws Exception {
        Instant past = Instant.now().minusSeconds(3600);
        assertThat(authenticated(base().issuedAt(Date.from(past.minusSeconds(60)))
                .expiration(Date.from(past)).signWith(key).compact())).isFalse();
    }

    @Test
    void rejectsWrongIssuer() throws Exception {
        assertThat(authenticated(base().issuer("evil").signWith(key).compact())).isFalse();
    }

    @Test
    void rejectsWrongAudience() throws Exception {
        Instant now = Instant.now();
        String onlyWrong = Jwts.builder().subject(uid.toString()).issuer("careerpilot")
                .audience().add("some-other-service").and().expiration(Date.from(now.plusSeconds(300)))
                .claim("org", oid.toString()).claim("email", "a@b.com").claim("role", "USER").signWith(key).compact();
        assertThat(authenticated(onlyWrong)).isFalse();
    }

    @Test
    void rejectsMissingAudience() throws Exception {
        Instant now = Instant.now();
        String noAud = Jwts.builder().subject(uid.toString()).issuer("careerpilot")
                .expiration(Date.from(now.plusSeconds(300)))
                .claim("org", oid.toString()).claim("email", "a@b.com").claim("role", "USER").signWith(key).compact();
        assertThat(authenticated(noAud)).isFalse();
    }

    @Test
    void rejectsUnsignedAlgNoneToken() throws Exception {
        assertThat(authenticated(base().compact())).isFalse();
    }

    @Test
    void rejectsGarbageAndMissingHeader() throws Exception {
        assertThat(authenticated("not.a.jwt")).isFalse();
        var req = new MockHttpServletRequest();
        filter.doFilter(req, new MockHttpServletResponse(), mock(FilterChain.class));
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
