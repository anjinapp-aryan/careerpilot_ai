package ai.careerpilot.security;

import ai.careerpilot.service.RefreshTokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Daily purge of long-expired/revoked refresh-token rows. Never throws. */
@Component
@ConditionalOnProperty(name = "security.jwt.refresh-cleanup-enabled", havingValue = "true", matchIfMissing = true)
public class RefreshTokenCleanupScheduler {
    private static final Logger log = LoggerFactory.getLogger(RefreshTokenCleanupScheduler.class);
    private final RefreshTokenService tokens;

    public RefreshTokenCleanupScheduler(RefreshTokenService tokens) { this.tokens = tokens; }

    @Scheduled(cron = "${security.jwt.refresh-cleanup-cron:0 30 3 * * *}")
    public void run() {
        try {
            int n = tokens.cleanup();
            if (n > 0) log.info("Refresh-token cleanup removed {} stale rows", n);
        } catch (Exception e) {
            log.warn("Refresh-token cleanup failed: {}", e.toString());
        }
    }
}
