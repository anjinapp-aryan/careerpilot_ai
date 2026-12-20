package ai.careerpilot.security.ratelimit;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;

/**
 * Peeks at most {@code max} bytes of the body (for extracting the login email) and replays them,
 * followed by the untouched remainder, to downstream readers. Bounded: never buffers more than max+1.
 */
final class CachedBodyRequest extends HttpServletRequestWrapper {

    private final byte[] head;
    private final boolean truncated;
    private final ServletInputStream original;

    CachedBodyRequest(HttpServletRequest request, int max) throws IOException {
        super(request);
        this.original = request.getInputStream();
        byte[] buf = original.readNBytes(max + 1);
        this.truncated = buf.length > max;
        this.head = buf;
    }

    /** The peeked bytes, or null when the body exceeded the cap (caller should not parse). */
    byte[] peeked() {
        return truncated ? null : head;
    }

    @Override
    public ServletInputStream getInputStream() {
        InputStream seq = new SequenceInputStream(new ByteArrayInputStream(head), original);
        return new ServletInputStream() {
            @Override public int read() throws IOException { return seq.read(); }
            @Override public int read(byte[] b, int off, int len) throws IOException { return seq.read(b, off, len); }
            @Override public boolean isFinished() { return false; }
            @Override public boolean isReady() { return true; }
            @Override public void setReadListener(ReadListener l) { throw new UnsupportedOperationException(); }
        };
    }
}
