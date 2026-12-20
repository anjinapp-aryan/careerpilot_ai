package ai.careerpilot.security.ratelimit;

/** The backing store could not answer. Never carries request data. */
public class RateLimitStoreException extends RuntimeException {
    public RateLimitStoreException(String message, Throwable cause) {
        super(message, cause);
    }

    public RateLimitStoreException(String message) {
        super(message);
    }
}
