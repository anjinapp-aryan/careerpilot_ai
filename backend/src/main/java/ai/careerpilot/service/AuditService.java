package ai.careerpilot.service;

import ai.careerpilot.domain.AuditLog;
import ai.careerpilot.repo.AuditLogRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

/**
 * Phase 8.1 — the {@code audit_logs} table and repository have existed since {@code V1__init.sql}
 * with zero writers (confirmed by architecture review). This is the first writer: security-relevant
 * events only (login/register success and failure) rather than a general-purpose audit-everything
 * facility, which would be a much larger surface than this hardening pass calls for. Follows the
 * same non-throwing, dark-shipped convention as every other side-effect service in this codebase —
 * a write failure is logged and swallowed, never propagated to the caller.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditLogRepository repo;
    private final boolean enabled;
    private final ObjectMapper mapper = new ObjectMapper();

    private final ai.careerpilot.security.ratelimit.ClientIpResolver ipResolver;

    @org.springframework.beans.factory.annotation.Autowired
    public AuditService(AuditLogRepository repo, @Value("${security.audit.enabled:false}") boolean enabled,
                        ai.careerpilot.security.ratelimit.ClientIpResolver ipResolver) {
        this.repo = repo;
        this.enabled = enabled;
        this.ipResolver = ipResolver;
    }

    /** Test/legacy constructor: without a resolver only the socket peer address is recorded (never a client-supplied header). */
    public AuditService(AuditLogRepository repo, boolean enabled) {
        this(repo, enabled, null);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void log(UUID orgId, UUID userId, String actorEmail, String action, String targetType, String targetId,
                    HttpServletRequest request, Map<String, Object> metadata) {
        if (!enabled) return;
        try {
            repo.save(AuditLog.builder()
                    .orgId(orgId)
                    .userId(userId)
                    .actorEmail(actorEmail)
                    .action(action)
                    .targetType(targetType)
                    .targetId(targetId)
                    .ip(request != null ? clientIp(request) : null)
                    .userAgent(request != null ? request.getHeader("User-Agent") : null)
                    .metadata(mapper.writeValueAsString(metadata == null ? Map.of() : metadata))
                    .build());
        } catch (Exception e) {
            log.warn("Audit log write failed action={}: {}", action, e.toString());
        }
    }

    private String clientIp(HttpServletRequest request) {
        // Trusted-proxy aware: X-Forwarded-For is only honoured when the peer is a configured trusted proxy.
        return ipResolver != null ? ipResolver.resolve(request) : request.getRemoteAddr();
    }
}
