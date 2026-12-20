package ai.careerpilot.security.qa;

import ai.careerpilot.security.AuthenticatedUser;
import ai.careerpilot.security.JwtAuthFilter;
import ai.careerpilot.security.JwtService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** AGENT F (independent QA): adversarial JWT parsing + JwtAuthFilter behaviour. */
class JwtAndAuthFilterQaTest {

    static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";
    JwtService jwt;
    JwtAuthFilter filter;
    final UUID uid = UUID.randomUUID(), org = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        jwt = new JwtService();
        ReflectionTestUtils.setField(jwt, "secret", SECRET);
        ReflectionTestUtils.setField(jwt, "accessTtlMinutes", 15L);
        ReflectionTestUtils.setField(jwt, "audience", "careerpilot-api");
        ReflectionTestUtils.invokeMethod(jwt, "init");
        filter = new JwtAuthFilter(jwt);
        SecurityContextHolder.clearContext();
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    SecretKey key(String s) { return Keys.hmacShaKeyFor(s.getBytes(StandardCharsets.UTF_8)); }

    String forged(SecretKey k, String iss, String aud, Date exp, String role, boolean withOrg) {
        var b = Jwts.builder().subject(uid.toString()).issuer(iss).audience().add(aud).and()
                .issuedAt(new Date()).expiration(exp).claim("email", "a@b.c");
        if (role != null) b.claim("role", role);
        if (withOrg) b.claim("org", org.toString());
        return b.signWith(k, Jwts.SIG.HS256).compact();
    }

    Date in(long ms) { return new Date(System.currentTimeMillis() + ms); }

    // -------- JwtService.parse ----------
    @Test void validTokenParses() {
        assertThat(jwt.parse(forged(key(SECRET), "careerpilot", "careerpilot-api", in(60_000), "USER", true)).getSubject())
                .isEqualTo(uid.toString());
    }

    @Test void algNoneUnsignedTokenRejected() {
        String h = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes());
        String p = Base64.getUrlEncoder().withoutPadding().encodeToString(("{\"sub\":\"" + uid + "\",\"iss\":\"careerpilot\",\"aud\":\"careerpilot-api\","
                + "\"exp\":" + (System.currentTimeMillis() / 1000 + 600) + ",\"org\":\"" + org + "\",\"role\":\"ADMIN\"}").getBytes());
        for (String t : new String[]{h + "." + p + ".", h + "." + p, h + "." + p + ".AAAA"}) {
            assertThatThrownBy(() -> jwt.parse(t)).as(t).isInstanceOf(io.jsonwebtoken.JwtException.class);
        }
    }

    @Test void wrongKeyRejected() {
        assertThatThrownBy(() -> jwt.parse(forged(key("ffffffffffffffffffffffffffffffffffffffff"), "careerpilot", "careerpilot-api", in(60_000), "ADMIN", true)))
                .isInstanceOf(io.jsonwebtoken.JwtException.class);
    }

    @Test void wrongIssuerAudienceExpiredRejected() {
        SecretKey k = key(SECRET);
        assertThatThrownBy(() -> jwt.parse(forged(k, "evil", "careerpilot-api", in(60_000), "USER", true))).isInstanceOf(io.jsonwebtoken.JwtException.class);
        assertThatThrownBy(() -> jwt.parse(forged(k, "careerpilot", "other-aud", in(60_000), "USER", true))).isInstanceOf(io.jsonwebtoken.JwtException.class);
        assertThatThrownBy(() -> jwt.parse(forged(k, "careerpilot", "careerpilot-api", in(-1_000), "USER", true))).isInstanceOf(io.jsonwebtoken.JwtException.class);
    }

    @Test void tamperedRoleClaimWithoutResignRejected() {
        String t = forged(key(SECRET), "careerpilot", "careerpilot-api", in(60_000), "USER", true);
        String[] parts = t.split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8).replace("\"USER\"", "\"ADMIN\"");
        String tampered = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + "." + parts[2];
        assertThatThrownBy(() -> jwt.parse(tampered)).isInstanceOf(io.jsonwebtoken.JwtException.class);
    }

    @Test void hs384WithSameSecretIsAcceptedButNotAnEscalation() {
        // Documented: key type constrains family (HMAC), HS384 with the SAME secret is accepted. Not exploitable without the secret.
        String t = Jwts.builder().subject(uid.toString()).issuer("careerpilot").audience().add("careerpilot-api").and()
                .expiration(in(60_000)).claim("org", org.toString()).claim("role", "USER")
                .signWith(key(SECRET), Jwts.SIG.HS384).compact();
        assertThat(jwt.parse(t).getSubject()).isEqualTo(uid.toString());
    }

    @Test void opaqueRefreshTokenCannotBeUsedAsAccessToken() {
        String opaque = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
        assertThatThrownBy(() -> jwt.parse(opaque)).isInstanceOf(io.jsonwebtoken.JwtException.class);
    }

    // -------- JwtAuthFilter ----------
    private MockHttpServletResponse run(String authHeader) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/x");
        if (authHeader != null) req.addHeader("Authorization", authHeader);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res;
    }

    @Test void malformedHeadersNeverAuthenticate() throws Exception {
        for (String h : new String[]{null, "", "Bearer", "Bearer ", "Bearer   ", "bearer x", "Basic abc", "Bearer a.b.c",
                "Bearer " + "A".repeat(10_000), "Bearer \u0000", "Bearer null"}) {
            SecurityContextHolder.clearContext();
            run(h);
            assertThat(SecurityContextHolder.getContext().getAuthentication()).as("header=" + h).isNull();
        }
    }

    @Test void validUserTokenYieldsUserRoleNotAdmin() throws Exception {
        run("Bearer " + jwt.issueAccessToken(uid, org, "a@b.c", "USER"));
        var a = SecurityContextHolder.getContext().getAuthentication();
        assertThat(a.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_USER");
        assertThat(((AuthenticatedUser) a.getPrincipal()).role()).isEqualTo("USER");
    }

    @Test void legacyOwnerRoleGetsNoAdminAuthority() throws Exception {
        run("Bearer " + jwt.issueAccessToken(uid, org, "a@b.c", "OWNER"));
        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                .extracting(Object::toString).doesNotContain("ROLE_ADMIN");
    }

    /** A correctly-signed token lacking the "org" claim is rejected (unauthenticated -> 401), never an NPE/500. */
    @Test void signedTokenMissingOrgClaimIsNowRejected() throws Exception {
        String t = forged(key(SECRET), "careerpilot", "careerpilot-api", in(60_000), "USER", false);
        run("Bearer " + t);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    /** A signed token with no role never authenticates (no "ROLE_null" authority). */
    @Test void signedTokenMissingRoleIsNowRejected() throws Exception {
        run("Bearer " + forged(key(SECRET), "careerpilot", "careerpilot-api", in(60_000), null, true));
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test void expiredTokenLeavesNoAuthentication() throws Exception {
        run("Bearer " + forged(key(SECRET), "careerpilot", "careerpilot-api", in(-5_000), "ADMIN", true));
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
