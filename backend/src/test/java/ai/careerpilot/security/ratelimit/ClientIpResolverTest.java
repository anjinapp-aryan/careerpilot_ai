package ai.careerpilot.security.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ClientIpResolverTest {

    private final ClientIpResolver resolver = new ClientIpResolver(List.of("127.0.0.1/32", "::1/128", "172.16.0.0/12"));

    private static MockHttpServletRequest req(String remote, String... xff) {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr(remote);
        for (String h : xff) {
            r.addHeader("X-Forwarded-For", h);
        }
        return r;
    }

    @Test
    void untrustedDirectPeerHeaderIsIgnored() {
        assertThat(resolver.resolve(req("203.0.113.9", "1.2.3.4"))).isEqualTo("203.0.113.9");
    }

    @Test
    void noHeaderUsesRemoteAddr() {
        assertThat(resolver.resolve(req("127.0.0.1"))).isEqualTo("127.0.0.1");
    }

    @Test
    void trustedProxyWithSingleEntryUsesIt() {
        assertThat(resolver.resolve(req("127.0.0.1", "198.51.100.7"))).isEqualTo("198.51.100.7");
    }

    @Test
    void spoofedLeftmostIsIgnoredRightmostUntrustedWins() {
        // client sent "1.2.3.4"; nginx (overwrite mode would drop it, append mode keeps it) appended the real peer
        assertThat(resolver.resolve(req("127.0.0.1", "1.2.3.4, 198.51.100.7"))).isEqualTo("198.51.100.7");
    }

    @Test
    void trustedHopsOnTheRightAreSkipped() {
        assertThat(resolver.resolve(req("172.18.0.1", "9.9.9.9, 198.51.100.7, 172.18.0.5, 127.0.0.1")))
                .isEqualTo("198.51.100.7");
    }

    @Test
    void multipleHeaderLinesAreTreatedAsOneList() {
        assertThat(resolver.resolve(req("127.0.0.1", "1.2.3.4", "198.51.100.7"))).isEqualTo("198.51.100.7");
    }

    @Test
    void malformedEntryFallsBackToRemoteAddr() {
        assertThat(resolver.resolve(req("127.0.0.1", "198.51.100.7, not-an-ip"))).isEqualTo("127.0.0.1");
        assertThat(resolver.resolve(req("127.0.0.1", "999.1.1.1"))).isEqualTo("127.0.0.1");
        assertThat(resolver.resolve(req("127.0.0.1", "evil.example.com"))).isEqualTo("127.0.0.1");
        assertThat(resolver.resolve(req("127.0.0.1", "1.2.3.4:8080"))).isEqualTo("127.0.0.1");
        assertThat(resolver.resolve(req("127.0.0.1", ""))).isEqualTo("127.0.0.1");
    }

    @Test
    void allTrustedChainFallsBackToRemoteAddr() {
        assertThat(resolver.resolve(req("127.0.0.1", "172.17.0.2, 127.0.0.1"))).isEqualTo("127.0.0.1");
    }

    @Test
    void ipv6ClientAndLoopbackProxy() {
        assertThat(resolver.resolve(req("0:0:0:0:0:0:0:1", "2001:db8::5"))).isEqualTo("2001:db8:0:0:0:0:0:5");
    }

    @Test
    void ipv4MappedLoopbackPeerIsTrusted() {
        assertThat(resolver.resolve(req("::ffff:127.0.0.1", "198.51.100.7"))).isEqualTo("198.51.100.7");
    }

    @Test
    void dockerBridgeRangeBoundaries() {
        assertThat(resolver.resolve(req("172.31.255.255", "198.51.100.7"))).isEqualTo("198.51.100.7"); // inside /12
        assertThat(resolver.resolve(req("172.32.0.1", "198.51.100.7"))).isEqualTo("172.32.0.1");       // outside
        assertThat(resolver.resolve(req("10.0.0.5", "198.51.100.7"))).isEqualTo("10.0.0.5");           // not trusted by default
    }

    @Test
    void invalidConfigEntriesAreSkippedNotFatal() {
        ClientIpResolver r = new ClientIpResolver(List.of("bogus", "10.0.0.0/99", "127.0.0.1"));
        assertThat(r.resolve(req("127.0.0.1", "198.51.100.7"))).isEqualTo("198.51.100.7");
        assertThat(r.resolve(req("10.0.0.5", "198.51.100.7"))).isEqualTo("10.0.0.5");
    }

    @Test
    void emptyTrustListMeansHeaderNeverBelieved() {
        assertThat(new ClientIpResolver(List.of()).resolve(req("127.0.0.1", "198.51.100.7"))).isEqualTo("127.0.0.1");
    }

    @Test
    void headerHiddenByForwardedHeaderFilterWrapperIsStillReadFromContainerRequest() {
        MockHttpServletRequest container = req("127.0.0.1", "1.2.3.4, 198.51.100.7");
        HttpServletRequest hiding = new HttpServletRequestWrapper(container) { // what ForwardedHeaderFilter does
            @Override public String getHeader(String n) { return n.equalsIgnoreCase("X-Forwarded-For") ? null : super.getHeader(n); }
            @Override public Enumeration<String> getHeaders(String n) {
                return n.equalsIgnoreCase("X-Forwarded-For") ? Collections.emptyEnumeration() : super.getHeaders(n);
            }
        };
        assertThat(resolver.resolve(hiding)).isEqualTo("198.51.100.7");
    }
}
