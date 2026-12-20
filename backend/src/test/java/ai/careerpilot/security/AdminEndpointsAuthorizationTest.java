package ai.careerpilot.security;

import ai.careerpilot.api.AdminCandidateProfileController;
import ai.careerpilot.api.AdminJobIntelligenceController;
import ai.careerpilot.api.AdminStatsController;
import ai.careerpilot.api.JobController;
import ai.careerpilot.api.JobDiscoveryController;
import ai.careerpilot.api.RetentionController;
import ai.careerpilot.jobdiscovery.JobAggregationService;
import ai.careerpilot.jobdiscovery.JobEmbeddingService;
import ai.careerpilot.jobdiscovery.enrich.JobAiEnrichmentService;
import ai.careerpilot.jobdiscovery.dedup.JobDuplicateDetectionService;
import ai.careerpilot.repo.JobFetchAuditRepository;
import ai.careerpilot.repo.RecommendationAuditRepository;
import ai.careerpilot.service.JobMatchExplanationService;
import ai.careerpilot.service.JobRecommendationService;
import ai.careerpilot.service.JobService;
import ai.careerpilot.service.profile.CandidateProfileBackfillService;
import ai.careerpilot.jobdiscovery.AdminStatsService;
import ai.careerpilot.retention.RetentionService;
import ai.careerpilot.jobdiscovery.JobIntelligenceBackfillService;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Phase 1 hardening: every platform-global / costly endpoint requires the ADMIN role.
 * USER and legacy OWNER get 403; unauthenticated (null principal — SecurityConfig returns the 401
 * before this in production) gets 401; ADMIN gets through.
 */
class AdminEndpointsAuthorizationTest {

    private static AuthenticatedUser as(String role) {
        return new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "x@y.com", role);
    }

    private record Endpoint(String name, Consumer<AuthenticatedUser> call) {}

    private static List<Endpoint> endpoints() {
        AdminStatsController stats = new AdminStatsController(mock(AdminStatsService.class));
        AdminCandidateProfileController profile =
                new AdminCandidateProfileController(mock(CandidateProfileBackfillService.class), true);
        AdminJobIntelligenceController intel =
                new AdminJobIntelligenceController(mock(JobIntelligenceBackfillService.class));
        RetentionController retention = new RetentionController(mock(RetentionService.class));
        JobDiscoveryController lake = new JobDiscoveryController(
                mock(ai.careerpilot.jobdiscovery.lake.JobLakeDiscoveryOrchestrator.class),
                mock(ai.careerpilot.jobdiscovery.lake.JobDiscoveryAuditService.class),
                mock(ai.careerpilot.jobdiscovery.lake.JobLakeMetrics.class),
                mock(ai.careerpilot.repo.JobLakeRepository.class),
                List.of());
        JobController jobs = new JobController(mock(JobService.class), mock(JobRecommendationService.class),
                mock(JobAggregationService.class), mock(JobFetchAuditRepository.class),
                mock(JobMatchExplanationService.class), mock(JobEmbeddingService.class),
                mock(JobAiEnrichmentService.class), mock(JobDuplicateDetectionService.class),
                mock(RecommendationAuditRepository.class));

        List<Endpoint> l = new ArrayList<>();
        l.add(new Endpoint("stats/provider-health", stats::providerHealth));
        l.add(new Endpoint("stats/discovery", stats::discoveryStats));
        l.add(new Endpoint("stats/skill-heatmap", u -> stats.skillHeatmap(u, 20)));
        l.add(new Endpoint("stats/salary-intelligence", stats::salaryIntelligence));
        l.add(new Endpoint("stats/enrichment-metrics", stats::enrichmentMetrics));
        l.add(new Endpoint("stats/duplicates", stats::duplicateStats));
        l.add(new Endpoint("candidate-profile/backfill", u -> profile.backfill(u, true)));
        l.add(new Endpoint("job-intelligence/backfill", intel::backfill));
        l.add(new Endpoint("retention/status", retention::status));
        l.add(new Endpoint("retention/run", retention::run));
        l.add(new Endpoint("lake/run", lake::run));
        l.add(new Endpoint("jobs/embeddings/backfill", u -> jobs.backfillEmbeddings(u, null)));
        l.add(new Endpoint("jobs/enrich/backfill", u -> jobs.backfillEnrichment(u, null)));
        l.add(new Endpoint("jobs/dedup/backfill", u -> jobs.backfillDedup(u, null)));
        l.add(new Endpoint("jobs/{id}/enrich", u -> jobs.enrichOne(u, UUID.randomUUID())));
        l.add(new Endpoint("jobs/discovery/run", jobs::runDiscovery));
        l.add(new Endpoint("jobs/discovery/audit", jobs::discoveryAudit));
        l.add(new Endpoint("jobs/discovery/backfill/{provider}", u -> jobs.backfillProvider(u, "adzuna", null)));
        l.add(new Endpoint("jobs/discovery/backfill", u -> jobs.backfillWindow(u, "24h")));
        return l;
    }

    /** @return HTTP status the call would produce for authorization purposes (200 = passed the guard). */
    private static int status(Consumer<AuthenticatedUser> call, AuthenticatedUser u) {
        try {
            call.accept(u);
            return 200;
        } catch (ResponseStatusException e) {
            return e.getStatusCode().value();
        } catch (RuntimeException e) {
            return 200; // got past the guard and failed later on unrelated mock plumbing
        }
    }

    @TestFactory
    List<DynamicTest> everyAdminEndpointEnforcesAdminOnly() {
        List<DynamicTest> tests = new ArrayList<>();
        for (Endpoint e : endpoints()) {
            tests.add(DynamicTest.dynamicTest(e.name() + " unauthenticated -> 401",
                    () -> assertThat(status(e.call(), null)).isEqualTo(401)));
            tests.add(DynamicTest.dynamicTest(e.name() + " USER -> 403",
                    () -> assertThat(status(e.call(), as("USER"))).isEqualTo(403)));
            tests.add(DynamicTest.dynamicTest(e.name() + " legacy OWNER -> 403",
                    () -> assertThat(status(e.call(), as("OWNER"))).isEqualTo(403)));
            tests.add(DynamicTest.dynamicTest(e.name() + " ADMIN -> passes guard",
                    () -> assertThat(status(e.call(), as("ADMIN"))).isNotIn(401, 403)));
        }
        return tests;
    }

    @Test
    void roleMatchIsExactAndCaseSensitive() {
        assertThat(AdminGuard.isAdmin(as("admin"))).isFalse();
        assertThat(AdminGuard.isAdmin(as("ROLE_ADMIN"))).isFalse();
        assertThat(AdminGuard.isAdmin(as(null))).isFalse();
        assertThat(AdminGuard.isAdmin(as("ADMIN"))).isTrue();
    }
}
