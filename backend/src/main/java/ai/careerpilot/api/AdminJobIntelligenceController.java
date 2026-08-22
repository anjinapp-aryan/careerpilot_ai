package ai.careerpilot.api;

import ai.careerpilot.jobdiscovery.JobIntelligenceBackfillService;
import ai.careerpilot.jobdiscovery.JobIntelligenceBackfillService.BackfillReport;
import ai.careerpilot.security.AuthenticatedUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Set;

/**
 * Phase 4 — Career Intelligence roadmap. Ops-only trigger for {@link
 * JobIntelligenceBackfillService}, same shape as {@link AdminCandidateProfileController}: manual
 * admin-role check (no {@code @PreAuthorize} anywhere in this codebase), one capped/idempotent
 * call per request. No feature flag — the backfill is deterministic and cheap (no LLM, no
 * external call), so unlike the candidate-profile backfill there's no budget to protect and no
 * {@code dryRun} needed; a request simply processes up to the configured per-run cap.
 */
@RestController
@RequestMapping("/api/admin/job-intelligence")
public class AdminJobIntelligenceController {

    private static final Logger log = LoggerFactory.getLogger(AdminJobIntelligenceController.class);
    private static final Set<String> ADMIN_ROLES = Set.of("OWNER", "ADMIN");

    private final JobIntelligenceBackfillService backfill;

    public AdminJobIntelligenceController(JobIntelligenceBackfillService backfill) {
        this.backfill = backfill;
    }

    /** Backfill persisted job intelligence for existing jobs missing it. Idempotent, safe to re-run. */
    @PostMapping("/backfill")
    public ResponseEntity<BackfillReport> backfill(AuthenticatedUser user) {
        if (user == null || !ADMIN_ROLES.contains(user.role())) {
            return ResponseEntity.status(403).build();
        }
        log.info("JOB_INTELLIGENCE_BACKFILL requested by user={} role={}", user.userId(), user.role());
        return ResponseEntity.ok(backfill.backfillMissingIntelligence());
    }
}
