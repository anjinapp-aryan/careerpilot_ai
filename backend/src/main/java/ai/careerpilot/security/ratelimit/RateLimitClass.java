package ai.careerpilot.security.ratelimit;

/** Request classes with independent thresholds. {@code sensitive} classes fail closed. */
public enum RateLimitClass {
    LOGIN_IP("login-ip", true),
    LOGIN_ACCOUNT("login-account", true),
    REGISTER("register", true),
    REFRESH("refresh", true),
    AUTH_OTHER("auth-other", true),
    AI("ai", false),
    GENERAL_USER("general-user", false),
    GENERAL_IP("general-ip", false);

    private final String key;
    private final boolean sensitive;

    RateLimitClass(String key, boolean sensitive) {
        this.key = key;
        this.sensitive = sensitive;
    }

    public String key() {
        return key;
    }

    /** Sensitive = credential endpoints: never unlimited, even when the store is down. */
    public boolean sensitive() {
        return sensitive;
    }
}
