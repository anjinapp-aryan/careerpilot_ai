package ai.careerpilot.security.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Resolves the real client address safely.
 * <ul>
 *   <li>The TCP peer ({@code getRemoteAddr()}) is the default and is what is used unless it is a
 *       configured trusted proxy.</li>
 *   <li>Only then is {@code X-Forwarded-For} consulted, walked from the RIGHT: trusted proxies are
 *       skipped and the first untrusted entry is the client. The left-most (client-writable) value is
 *       never preferred. Any malformed entry, or an all-trusted chain, falls back to the peer.</li>
 *   <li>No DNS is ever performed: entries must be IP literals.</li>
 * </ul>
 * Spring's {@code ForwardedHeaderFilter} (active because {@code server.forward-headers-strategy=framework})
 * hides {@code X-Forwarded-For} from the wrapped request it passes on, and does not change
 * {@code getRemoteAddr()}; the header is therefore read from the innermost (container) request.
 */
@Component
public class ClientIpResolver {

    private static final Logger log = LoggerFactory.getLogger(ClientIpResolver.class);
    private static final String XFF = "X-Forwarded-For";

    private record Cidr(byte[] net, int prefix) {
        boolean contains(byte[] addr) {
            if (addr.length != net.length) {
                return false;
            }
            int full = prefix / 8;
            for (int i = 0; i < full; i++) {
                if (addr[i] != net[i]) {
                    return false;
                }
            }
            int rem = prefix % 8;
            if (rem == 0) {
                return true;
            }
            int mask = 0xFF << (8 - rem) & 0xFF;
            return (addr[full] & mask) == (net[full] & mask);
        }
    }

    private final List<Cidr> trusted;

    @Autowired
    public ClientIpResolver(RateLimitProperties props) {
        this(props.getTrustedProxies());
    }

    public ClientIpResolver(List<String> trustedProxies) {
        List<Cidr> list = new ArrayList<>();
        for (String raw : trustedProxies == null ? List.<String>of() : trustedProxies) {
            Cidr c = parseCidr(raw == null ? "" : raw.trim());
            if (c == null) {
                if (raw != null && !raw.isBlank()) {
                    log.warn("RateLimit: ignoring invalid trusted-proxy entry '{}'", raw);
                }
            } else {
                list.add(c);
            }
        }
        this.trusted = Collections.unmodifiableList(list);
    }

    public String resolve(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        byte[] remoteBytes = literal(remote);
        if (remoteBytes == null || !isTrusted(remoteBytes)) {
            return remote;
        }
        String xff = rawHeader(request);
        if (xff == null || xff.isBlank()) {
            return remote;
        }
        String[] parts = xff.split(",");
        for (int i = parts.length - 1; i >= 0; i--) {
            String entry = parts[i].trim();
            byte[] b = literal(entry);
            if (b == null) {
                return remote; // malformed anywhere on the walk -> distrust the header entirely
            }
            if (!isTrusted(b)) {
                return normalize(b);
            }
        }
        return remote;
    }

    boolean isTrusted(byte[] addr) {
        for (Cidr c : trusted) {
            if (c.contains(addr)) {
                return true;
            }
        }
        return false;
    }

    private static String rawHeader(HttpServletRequest request) {
        HttpServletRequest r = request;
        while (r instanceof HttpServletRequestWrapper w && w.getRequest() instanceof HttpServletRequest inner) {
            r = inner;
        }
        // Prefer the container's view; if the wrapper chain hides it, fall back to what the caller sees.
        java.util.Enumeration<String> e = r.getHeaders(XFF);
        if (e == null || !e.hasMoreElements()) {
            e = request.getHeaders(XFF);
        }
        if (e == null || !e.hasMoreElements()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        while (e.hasMoreElements()) { // several header lines are equivalent to one comma-joined line
            if (!sb.isEmpty()) {
                sb.append(',');
            }
            sb.append(e.nextElement());
        }
        return sb.toString();
    }

    private static String normalize(byte[] b) {
        try {
            return InetAddress.getByAddress(b).getHostAddress();
        } catch (UnknownHostException ex) {
            return "unknown";
        }
    }

    /** Parses an IP literal only (never resolves a name). Returns null if not a literal. */
    static byte[] literal(String s) {
        if (s == null || s.isEmpty() || s.length() > 45) {
            return null;
        }
        if (s.indexOf(':') < 0) {
            String[] o = s.split("\\.", -1);
            if (o.length != 4) {
                return null;
            }
            byte[] out = new byte[4];
            for (int i = 0; i < 4; i++) {
                if (o[i].isEmpty() || o[i].length() > 3 || !o[i].chars().allMatch(ch -> ch >= '0' && ch <= '9')) {
                    return null;
                }
                int v = Integer.parseInt(o[i]);
                if (v > 255) {
                    return null;
                }
                out[i] = (byte) v;
            }
            return out;
        }
        if (!validIpv6(s)) {
            return null; // structural check first: guarantees getByName below is numeric-only (no DNS lookup)
        }
        try {
            return InetAddress.getByName(s).getAddress();
        } catch (UnknownHostException ex) {
            return null;
        }
    }

    /** Strict structural IPv6 literal check (no zone ids, no brackets, optional trailing dotted IPv4). */
    private static boolean validIpv6(String s) {
        if (s.contains(":::")) {
            return false;
        }
        int dc = s.indexOf("::");
        if (dc >= 0 && s.indexOf("::", dc + 1) >= 0) {
            return false;
        }
        String head = dc >= 0 ? s.substring(0, dc) : s;
        String tail = dc >= 0 ? s.substring(dc + 2) : "";
        int groups = 0;
        for (int part = 0; part < 2; part++) {
            String seg = part == 0 ? head : tail;
            if (seg.isEmpty()) {
                if (dc < 0 && part == 0) {
                    return false;
                }
                continue;
            }
            String[] g = seg.split(":", -1);
            for (int i = 0; i < g.length; i++) {
                String x = g[i];
                boolean last = part == (dc >= 0 ? 1 : 0) && i == g.length - 1;
                if (x.indexOf('.') >= 0) {
                    if (!last || literal(x) == null || x.indexOf(':') >= 0) {
                        return false;
                    }
                    groups += 2;
                } else {
                    if (x.isEmpty() || x.length() > 4 || !x.chars().allMatch(ch -> (ch >= '0' && ch <= '9')
                            || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F'))) {
                        return false;
                    }
                    groups++;
                }
            }
        }
        return dc >= 0 ? groups <= 7 : groups == 8;
    }

    private static Cidr parseCidr(String s) {
        if (s.isEmpty()) {
            return null;
        }
        String addr = s;
        int prefix = -1;
        int slash = s.indexOf('/');
        if (slash >= 0) {
            addr = s.substring(0, slash);
            try {
                prefix = Integer.parseInt(s.substring(slash + 1));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        byte[] b = literal(addr);
        if (b == null) {
            return null;
        }
        if (prefix < 0) {
            prefix = b.length * 8;
        }
        if (prefix > b.length * 8) {
            return null;
        }
        return new Cidr(b, prefix);
    }
}
