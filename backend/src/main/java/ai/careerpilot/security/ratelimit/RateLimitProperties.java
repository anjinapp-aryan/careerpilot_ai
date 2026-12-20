package ai.careerpilot.security.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** Binds {@code security.rate-limit.*}. Defaults here are the documented production defaults. */
@Component
@ConfigurationProperties(prefix = "security.rate-limit")
public class RateLimitProperties {

    private boolean enabled = true;
    /** CIDRs (or single IPs) of reverse proxies whose X-Forwarded-For is believed. */
    private List<String> trustedProxies = new ArrayList<>(List.of("127.0.0.1/32", "::1/128", "172.16.0.0/12"));
    private int localFallbackMaxKeys = 50_000;
    /** Seconds to skip Redis after a failure, so a dead Redis does not add a timeout to every request. */
    private int redisBackoffSeconds = 10;

    private Policy login = new Policy(5, 60, 30, 3600);
    private Policy loginAccount = new Policy(10, 900, 0, 0);
    private Policy register = new Policy(3, 60, 10, 3600);
    private Policy refresh = new Policy(30, 60, 300, 3600);
    private Policy authOther = new Policy(20, 60, 0, 0);
    private Policy ai = new Policy(15, 60, 200, 3600);
    private Policy generalUser = new Policy(300, 60, 0, 0);
    private Policy generalIp = new Policy(600, 60, 0, 0);

    public Policy policyFor(RateLimitClass c) {
        return switch (c) {
            case LOGIN_IP -> login;
            case LOGIN_ACCOUNT -> loginAccount;
            case REGISTER -> register;
            case REFRESH -> refresh;
            case AUTH_OTHER -> authOther;
            case AI -> ai;
            case GENERAL_USER -> generalUser;
            case GENERAL_IP -> generalIp;
        };
    }

    /** Burst window plus an optional (max&gt;0) longer sustained window. */
    public static class Policy {
        private int burst;
        private int burstWindowSeconds;
        private int sustained;
        private int sustainedWindowSeconds;

        public Policy() {
        }

        public Policy(int burst, int burstWindowSeconds, int sustained, int sustainedWindowSeconds) {
            this.burst = burst;
            this.burstWindowSeconds = burstWindowSeconds;
            this.sustained = sustained;
            this.sustainedWindowSeconds = sustainedWindowSeconds;
        }

        public int getBurst() { return burst; }
        public void setBurst(int v) { this.burst = v; }
        public int getBurstWindowSeconds() { return burstWindowSeconds; }
        public void setBurstWindowSeconds(int v) { this.burstWindowSeconds = v; }
        public int getSustained() { return sustained; }
        public void setSustained(int v) { this.sustained = v; }
        public int getSustainedWindowSeconds() { return sustainedWindowSeconds; }
        public void setSustainedWindowSeconds(int v) { this.sustainedWindowSeconds = v; }
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { this.enabled = v; }
    public List<String> getTrustedProxies() { return trustedProxies; }
    public void setTrustedProxies(List<String> v) { this.trustedProxies = v; }
    public int getLocalFallbackMaxKeys() { return localFallbackMaxKeys; }
    public void setLocalFallbackMaxKeys(int v) { this.localFallbackMaxKeys = v; }
    public int getRedisBackoffSeconds() { return redisBackoffSeconds; }
    public void setRedisBackoffSeconds(int v) { this.redisBackoffSeconds = v; }
    public Policy getLogin() { return login; }
    public void setLogin(Policy v) { this.login = v; }
    public Policy getLoginAccount() { return loginAccount; }
    public void setLoginAccount(Policy v) { this.loginAccount = v; }
    public Policy getRegister() { return register; }
    public void setRegister(Policy v) { this.register = v; }
    public Policy getRefresh() { return refresh; }
    public void setRefresh(Policy v) { this.refresh = v; }
    public Policy getAuthOther() { return authOther; }
    public void setAuthOther(Policy v) { this.authOther = v; }
    public Policy getAi() { return ai; }
    public void setAi(Policy v) { this.ai = v; }
    public Policy getGeneralUser() { return generalUser; }
    public void setGeneralUser(Policy v) { this.generalUser = v; }
    public Policy getGeneralIp() { return generalIp; }
    public void setGeneralIp(Policy v) { this.generalIp = v; }
}
