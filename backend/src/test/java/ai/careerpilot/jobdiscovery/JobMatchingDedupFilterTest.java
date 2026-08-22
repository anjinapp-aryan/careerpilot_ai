package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.Job;
import ai.careerpilot.domain.JobDuplicate;
import ai.careerpilot.jobdiscovery.CandidateSignalResolver.CandidateMatchSignals;
import ai.careerpilot.jobdiscovery.cache.MatchCache;
import ai.careerpilot.jobdiscovery.cache.MatchCacheMetrics;
import ai.careerpilot.jobdiscovery.international.InternationalEligibilityFilter;
import ai.careerpilot.jobdiscovery.international.InternationalRoleTaxonomy;
import ai.careerpilot.jobdiscovery.international.SeniorityLevelClassifier;
import ai.careerpilot.repo.CandidateProfileVersionRepository;
import ai.careerpilot.repo.JobAiEnrichmentRepository;
import ai.careerpilot.repo.JobDuplicateRepository;
import ai.careerpilot.repo.JobRecommendationRepository;
import ai.careerpilot.repo.JobRepository;
import ai.careerpilot.repo.RecommendationAuditRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Phase 6 — fuzzy dedup integration. The similarity engine itself (embedding cosine + title/company
 * text confirmation) is unchanged and already covered by {@code DuplicateScoringTest} and {@code
 * JobDuplicateDetectionServiceTest} (exact duplicate, near duplicate, false-positive protection,
 * cross-source duplicate — all pre-existing, all still green). These tests pin the genuinely new
 * code: {@code JobMatchingService}'s pool filter reading {@code job_duplicates.canonical_job_id},
 * fail-open behavior for unchecked jobs, and the independent two-flag gate
 * ({@code jobs.dedup.enabled} for detection vs. {@code jobs.dedup.filter-enabled} for consumption).
 */
class JobMatchingDedupFilterTest {

    private final JobTaxonomy taxonomy = new JobTaxonomy();
    private final UUID userId = UUID.randomUUID();

    private CandidateMatchSignals signals() {
        return new CandidateMatchSignals(
                List.of("Java", "Spring Boot"), "Backend Engineer",
                List.of(), 5, null, JobScoring.PreferenceContext.empty(), List.of(), UUID.randomUUID(), "PROFILE");
    }

    private Job job(UUID id, String title) {
        return Job.builder().id(id).title(title).company("Acme").description("Java Spring Boot").build();
    }

    private JobMatchingService matcher(JobRepository jobs, JobRecommendationRepository recommendations,
                                       CandidateSignalResolver resolver, JobDuplicateRepository duplicates,
                                       boolean dedupFilterEnabled) {
        return new JobMatchingService(resolver, jobs, recommendations, new JobScoring(taxonomy), taxonomy,
                new RoleExclusionFilter(taxonomy), mock(CandidateProfileVersionRepository.class),
                mock(RecommendationAuditRepository.class), mock(JobAiEnrichmentRepository.class),
                new JobCategorizer(false), new PreferenceGate(new JobScoring(taxonomy)),
                new MatchCache(mock(StringRedisTemplate.class), new MatchCacheMetrics(), false),
                new ai.careerpilot.jobdiscovery.priority.PriorityEngine(false), new MustApplyEvaluator(),
                mock(ai.careerpilot.learning.recommendation.LearningRecommendationBooster.class),
                mock(ai.careerpilot.companyintel.CompanyKnowledgeBooster.class),
                mock(ai.careerpilot.memory.CareerMemoryBooster.class),
                new ai.careerpilot.intelligence.ProductionIntelligenceBooster(false),
                mock(ai.careerpilot.intelligence.ProductionIntelligenceService.class),
                new InternationalEligibilityFilter(new SeniorityLevelClassifier(taxonomy), new InternationalRoleTaxonomy(taxonomy), false, false),
                new AiAlignmentBooster(false), mock(ai.careerpilot.repo.CandidateProfileRepository.class),
                duplicates,
                new SourceQualityBooster(new SourceQualityClassifier(), false),
                false, 0, 0, false, false, false, 0, false, dedupFilterEnabled);
    }

    // ── Pure logic: isNonCanonicalDuplicate ─────────────────────────────────────────

    @Test
    void jobWithNoDuplicateRowIsNeverExcludedFailOpen() {
        Job j = job(UUID.randomUUID(), "Senior Java Engineer");
        assertFalse(JobMatchingService.isNonCanonicalDuplicate(j, Map.of()));
    }

    @Test
    void canonicalJobIsNeverExcluded() {
        UUID id = UUID.randomUUID();
        assertFalse(JobMatchingService.isNonCanonicalDuplicate(job(id, "Senior Java Engineer"), Map.of(id, id)));
    }

    @Test
    void nonCanonicalDuplicateIsExcluded() {
        UUID id = UUID.randomUUID();
        UUID canonical = UUID.randomUUID();
        assertTrue(JobMatchingService.isNonCanonicalDuplicate(job(id, "Senior Java Engineer"), Map.of(id, canonical)));
    }

    // ── End-to-end through refreshForUser ────────────────────────────────────────────

    @Test
    void flagOffIncludesEveryJobRegardlessOfDuplicateStatus() {
        JobRepository jobs = mock(JobRepository.class);
        JobRecommendationRepository recommendations = mock(JobRecommendationRepository.class);
        CandidateSignalResolver resolver = mock(CandidateSignalResolver.class);
        JobDuplicateRepository duplicates = mock(JobDuplicateRepository.class);
        Job dupe = job(UUID.randomUUID(), "Senior Java Engineer");

        when(resolver.resolve(userId)).thenReturn(Optional.of(signals()));
        when(jobs.findDiscoveredPool(anyInt())).thenReturn(List.of(dupe));
        when(recommendations.findByUserIdOrderByMatchScoreDesc(userId)).thenReturn(List.of());

        JobMatchingService matcher = matcher(jobs, recommendations, resolver, duplicates, false);
        int written = matcher.refreshForUser(userId);

        assertEquals(1, written, "flag off: dedup status never consulted, job is scored normally");
        verify(duplicates, never()).findByJobIdIn(any());
    }

    @Test
    void flagOnExcludesANonCanonicalDuplicateFromRecommendations() {
        JobRepository jobs = mock(JobRepository.class);
        JobRecommendationRepository recommendations = mock(JobRecommendationRepository.class);
        CandidateSignalResolver resolver = mock(CandidateSignalResolver.class);
        JobDuplicateRepository duplicates = mock(JobDuplicateRepository.class);
        UUID canonicalId = UUID.randomUUID();
        UUID dupeId = UUID.randomUUID();
        Job canonical = job(canonicalId, "Senior Java Engineer");
        Job dupe = job(dupeId, "Senior Java Engineer (Remote)");

        when(resolver.resolve(userId)).thenReturn(Optional.of(signals()));
        when(jobs.findDiscoveredPool(anyInt())).thenReturn(List.of(canonical, dupe));
        when(recommendations.findByUserIdOrderByMatchScoreDesc(userId)).thenReturn(List.of());
        when(duplicates.findByJobIdIn(any())).thenReturn(List.of(
                JobDuplicate.builder().jobId(canonicalId).canonicalJobId(canonicalId).duplicateGroupId(UUID.randomUUID()).build(),
                JobDuplicate.builder().jobId(dupeId).canonicalJobId(canonicalId).duplicateGroupId(UUID.randomUUID()).build()));

        JobMatchingService matcher = matcher(jobs, recommendations, resolver, duplicates, true);
        int written = matcher.refreshForUser(userId);

        assertEquals(1, written, "only the canonical job should be persisted as a recommendation");
    }

    @Test
    void flagOnKeepsUncheckedJobsFailOpen() {
        JobRepository jobs = mock(JobRepository.class);
        JobRecommendationRepository recommendations = mock(JobRecommendationRepository.class);
        CandidateSignalResolver resolver = mock(CandidateSignalResolver.class);
        JobDuplicateRepository duplicates = mock(JobDuplicateRepository.class);
        Job unchecked = job(UUID.randomUUID(), "Senior Java Engineer");

        when(resolver.resolve(userId)).thenReturn(Optional.of(signals()));
        when(jobs.findDiscoveredPool(anyInt())).thenReturn(List.of(unchecked));
        when(recommendations.findByUserIdOrderByMatchScoreDesc(userId)).thenReturn(List.of());
        when(duplicates.findByJobIdIn(any())).thenReturn(List.of()); // no row yet — not checked

        JobMatchingService matcher = matcher(jobs, recommendations, resolver, duplicates, true);
        int written = matcher.refreshForUser(userId);

        assertEquals(1, written, "an unchecked job must never disappear — fail-open");
    }

    @Test
    void flagOnKeepsLegitimatelyDifferentJobsBothCanonical() {
        JobRepository jobs = mock(JobRepository.class);
        JobRecommendationRepository recommendations = mock(JobRecommendationRepository.class);
        CandidateSignalResolver resolver = mock(CandidateSignalResolver.class);
        JobDuplicateRepository duplicates = mock(JobDuplicateRepository.class);
        UUID idA = UUID.randomUUID();
        UUID idB = UUID.randomUUID();
        Job a = job(idA, "Senior Java Engineer");
        Job b = job(idB, "Staff Java Architect");

        when(resolver.resolve(userId)).thenReturn(Optional.of(signals()));
        when(jobs.findDiscoveredPool(anyInt())).thenReturn(List.of(a, b));
        when(recommendations.findByUserIdOrderByMatchScoreDesc(userId)).thenReturn(List.of());
        when(duplicates.findByJobIdIn(any())).thenReturn(List.of(
                JobDuplicate.builder().jobId(idA).canonicalJobId(idA).duplicateGroupId(UUID.randomUUID()).build(),
                JobDuplicate.builder().jobId(idB).canonicalJobId(idB).duplicateGroupId(UUID.randomUUID()).build()));

        JobMatchingService matcher = matcher(jobs, recommendations, resolver, duplicates, true);
        int written = matcher.refreshForUser(userId);

        assertEquals(2, written, "two genuinely different jobs, each its own canonical, both must persist");
    }

    @Test
    void idempotentRepeatedRefreshNeverWritesToTheDuplicatesTable() {
        JobRepository jobs = mock(JobRepository.class);
        JobRecommendationRepository recommendations = mock(JobRecommendationRepository.class);
        CandidateSignalResolver resolver = mock(CandidateSignalResolver.class);
        JobDuplicateRepository duplicates = mock(JobDuplicateRepository.class);
        UUID canonicalId = UUID.randomUUID();
        UUID dupeId = UUID.randomUUID();

        when(resolver.resolve(userId)).thenReturn(Optional.of(signals()));
        when(jobs.findDiscoveredPool(anyInt())).thenReturn(List.of(job(canonicalId, "Senior Java Engineer"), job(dupeId, "Senior Java Eng")));
        when(recommendations.findByUserIdOrderByMatchScoreDesc(userId)).thenReturn(List.of());
        when(duplicates.findByJobIdIn(any())).thenReturn(List.of(
                JobDuplicate.builder().jobId(canonicalId).canonicalJobId(canonicalId).duplicateGroupId(UUID.randomUUID()).build(),
                JobDuplicate.builder().jobId(dupeId).canonicalJobId(canonicalId).duplicateGroupId(UUID.randomUUID()).build()));

        JobMatchingService matcher = matcher(jobs, recommendations, resolver, duplicates, true);
        matcher.refreshForUser(userId);
        int secondWritten = matcher.refreshForUser(userId);

        assertEquals(1, secondWritten, "second run scores the same, unmutated pool identically");
        verify(duplicates, never()).save(any()); // this read path never writes to job_duplicates
    }
}
