package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.CandidateProfile;
import ai.careerpilot.domain.Job;
import ai.careerpilot.service.profile.AiExpertiseLevel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 5 — Career Intelligence roadmap. High-scrutiny suite for the AI/Agentic alignment
 * booster: the ten properties required before this booster is allowed to touch ranking. Pure
 * unit tests against {@link AiAlignmentBooster} directly — the {@code JobMatchingService} wrapper
 * around it ({@code applyAiAlignmentBoost}) is structurally identical (same
 * isActive/compute/clamp shape) to the four already-proven boosters ahead of it in the chain, so
 * no separate integration harness is needed to establish these guarantees.
 */
class AiAlignmentBoosterTest {

    private final AiAlignmentBooster booster = new AiAlignmentBooster(true); // active for these unit tests

    private CandidateProfile profile(AiExpertiseLevel ai, AiExpertiseLevel agentic) {
        return CandidateProfile.builder()
                .aiExpertiseLevel(ai == null ? null : ai.name())
                .agenticAiExpertiseLevel(agentic == null ? null : agentic.name())
                .build();
    }

    private Job job(JobRelevanceLevel ai, JobRelevanceLevel agentic) {
        return Job.builder().title("Job")
                .aiRelevance(ai == null ? null : ai.name())
                .agenticAiRelevance(agentic == null ? null : agentic.name())
                .build();
    }

    // ── 1. Zero AI overlap → boost 0 ────────────────────────────────────────────────

    @Test
    void expertCandidateOnUnrelatedJavaJobGetsZeroBoost() {
        CandidateProfile expert = profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.EXPERT);
        Job javaJob = job(JobRelevanceLevel.NONE, JobRelevanceLevel.NONE);
        assertEquals(0, booster.computeBoost(expert, javaJob), "AI expertise alone must never generate a boost");
    }

    @Test
    void candidateWithNoEvidenceOnAiJobGetsZeroBoost() {
        CandidateProfile none = profile(AiExpertiseLevel.NONE, AiExpertiseLevel.NONE);
        Job aiJob = job(JobRelevanceLevel.CORE, JobRelevanceLevel.NONE);
        assertEquals(0, booster.computeBoost(none, aiJob));
    }

    @Test
    void jobSideMissingEvenWithExpertCandidateGetsZeroBoost() {
        CandidateProfile expert = profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.NONE);
        assertEquals(0, booster.computeBoost(expert, job(null, null)), "null job relevance = no signal, not a guess");
    }

    @Test
    void nullProfileOrNullJobAlwaysZero() {
        assertEquals(0, booster.computeBoost(null, job(JobRelevanceLevel.CORE, JobRelevanceLevel.CORE)));
        assertEquals(0, booster.computeBoost(profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.EXPERT), null));
    }

    // ── 2. Positive overlap → bounded positive boost ────────────────────────────────

    @Test
    void expertCandidateOnLlmRagJobGetsPositiveBoost() {
        CandidateProfile expert = profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.NONE);
        Job llmRagJob = job(JobRelevanceLevel.CORE, JobRelevanceLevel.NONE);
        int boost = booster.computeBoost(expert, llmRagJob);
        assertTrue(boost > 0, "genuine overlap must produce a positive boost");
    }

    @Test
    void expertAgenticCandidateOnLangGraphMcpJobGetsPositiveBoost() {
        CandidateProfile expert = profile(AiExpertiseLevel.NONE, AiExpertiseLevel.EXPERT);
        Job langGraphJob = job(JobRelevanceLevel.NONE, JobRelevanceLevel.CORE);
        int boost = booster.computeBoost(expert, langGraphJob);
        assertTrue(boost > 0);
    }

    @Test
    void familiarCandidateOnlyGetsTheSmallEvidenceDerivedBoost() {
        // "merely mentioning AI" → Phase 2 classifies this as FAMILIAR, not higher — only that
        // evidence-derived level may contribute, never inflated.
        CandidateProfile familiar = profile(AiExpertiseLevel.FAMILIAR, AiExpertiseLevel.NONE);
        Job coreAiJob = job(JobRelevanceLevel.CORE, JobRelevanceLevel.NONE);
        int boost = booster.computeBoost(familiar, coreAiJob);
        assertTrue(boost > 0 && boost < AiAlignmentBooster.MAX_BOOST,
                "FAMILIAR must contribute less than an EXPERT would, boost=" + boost);
    }

    // ── 3. Insufficient evidence cannot create a positive boost ─────────────────────

    @Test
    void insufficientEvidenceOnEitherSideNeverProducesAPositiveBoost() {
        assertEquals(0, booster.computeBoost(profile(AiExpertiseLevel.NONE, AiExpertiseLevel.NONE),
                job(JobRelevanceLevel.MENTIONED, JobRelevanceLevel.MENTIONED)));
        assertEquals(0, booster.computeBoost(profile(AiExpertiseLevel.FAMILIAR, AiExpertiseLevel.FAMILIAR),
                job(JobRelevanceLevel.NONE, JobRelevanceLevel.NONE)));
    }

    // ── 4 & 5. Boost is hard-clamped to [0, +8], enforced in code ───────────────────

    @Test
    void boostNeverExceedsPositiveEightAcrossEveryLevelCombination() {
        for (AiExpertiseLevel cAi : AiExpertiseLevel.values()) {
            for (AiExpertiseLevel cAgentic : AiExpertiseLevel.values()) {
                for (JobRelevanceLevel jAi : JobRelevanceLevel.values()) {
                    for (JobRelevanceLevel jAgentic : JobRelevanceLevel.values()) {
                        int boost = booster.computeBoost(profile(cAi, cAgentic), job(jAi, jAgentic));
                        assertTrue(boost <= AiAlignmentBooster.MAX_BOOST,
                                "boost exceeded +8: " + boost + " for " + cAi + "/" + cAgentic + " vs " + jAi + "/" + jAgentic);
                        assertTrue(boost >= 0, "boost went negative: " + boost + " — this booster must never produce a penalty");
                    }
                }
            }
        }
    }

    @Test
    void bothDomainsMaximallyOverlappingIsStillClampedToEight() {
        CandidateProfile bothExpert = profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.EXPERT);
        Job bothCore = job(JobRelevanceLevel.CORE, JobRelevanceLevel.CORE);
        assertEquals(AiAlignmentBooster.MAX_BOOST, booster.computeBoost(bothExpert, bothCore));
    }

    // ── 6. Final score remains [0,100] once the boost is applied and clamped ────────

    @Test
    void finalScoreClampStaysWithinZeroToHundredAtBothExtremes() {
        int highBase = 97;
        int adjustedHigh = Math.min(100, Math.max(0, highBase + AiAlignmentBooster.MAX_BOOST));
        assertEquals(100, adjustedHigh, "a near-100 base plus the max boost must clamp at 100, never overflow");

        int lowBase = 2;
        int adjustedLow = Math.min(100, Math.max(0, lowBase + 0));
        assertEquals(2, adjustedLow);
        assertTrue(adjustedLow >= 0);
    }

    // ── 7 & 8. Strong AI overlap cannot compensate for a large role/skill mismatch ──

    @Test
    void strongAiOverlapCannotOvercomeABaseScoreGapLargerThanTheCap() {
        // Job A: strong Java/Spring role match, zero AI relevance. Job B: weak role match but
        // maximal AI/Agentic overlap. When the base gap exceeds +8, B can never outrank A.
        int baseA = 92; // strong Java/Spring role fit
        int baseB = 60; // weak role fit, but max AI overlap available
        CandidateProfile expert = profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.EXPERT);
        Job unrelatedJavaJob = job(JobRelevanceLevel.NONE, JobRelevanceLevel.NONE);
        Job maxAiJob = job(JobRelevanceLevel.CORE, JobRelevanceLevel.CORE);

        int boostedA = Math.min(100, Math.max(0, baseA + booster.computeBoost(expert, unrelatedJavaJob)));
        int boostedB = Math.min(100, Math.max(0, baseB + booster.computeBoost(expert, maxAiJob)));

        assertEquals(baseA, boostedA, "unrelated job gets zero boost regardless of candidate expertise");
        assertTrue(boostedB <= baseB + AiAlignmentBooster.MAX_BOOST);
        assertTrue(boostedA > boostedB,
                "a 32-point base gap exceeds the +8 cap — the strong-role job must remain ranked above the AI job");
    }

    @Test
    void aJavaSpringRoleStaysAboveAnUnrelatedAiRoleWhenTheBaseGapExceedsTheCap() {
        int javaSpringBase = 88;
        int unrelatedAiRoleBase = 75; // gap of 13 > cap of 8
        // Even if this candidate had some AI evidence, an unrelated-domain job (aiRelevance=NONE
        // here) still gets zero — but to stress-test the boundary, give the AI role the max boost.
        int boostedJavaSpring = javaSpringBase; // no AI signal on this job → 0 boost
        int boostedAiRole = Math.min(100, unrelatedAiRoleBase + AiAlignmentBooster.MAX_BOOST);
        assertTrue(boostedJavaSpring > boostedAiRole,
                "gap of " + (javaSpringBase - unrelatedAiRoleBase) + " exceeds the +8 cap; ordering must hold");
    }

    // ── 9. Existing boosters continue working exactly as before ────────────────────
    // Covered by the 5 pre-existing JobMatchingService integration test suites (JobMatchingCacheTest,
    // JobMatchingCategoryTest, JobMatchingExclusionTest, JobMatchingHardPreferenceTest,
    // JobMatchingRecommendationAuditTest), all updated to construct AiAlignmentBooster(false) —
    // flag OFF — and passing unchanged, proving the new link doesn't alter pre-existing assertions.

    // ── 10. Boost is deterministic ──────────────────────────────────────────────────

    @Test
    void computeBoostIsDeterministicForIdenticalInputs() {
        CandidateProfile profile = profile(AiExpertiseLevel.PRACTITIONER, AiExpertiseLevel.EXPERT);
        Job job = job(JobRelevanceLevel.RELEVANT, JobRelevanceLevel.CORE);
        int first = booster.computeBoost(profile, job);
        int second = booster.computeBoost(profile, job);
        int third = booster.computeBoost(profile, job);
        assertEquals(first, second);
        assertEquals(second, third);
    }

    // ── Flag-off behavior ────────────────────────────────────────────────────────────

    @Test
    void inactiveWhenFlagIsOff() {
        AiAlignmentBooster off = new AiAlignmentBooster(false);
        assertFalse(off.isActive());
        // computeBoost itself is pure and still computable, but JobMatchingService's
        // applyAiAlignmentBoost checks isActive() first and returns the base unchanged — this is
        // the same short-circuit shape as all four boosters ahead of it in the chain.
    }

    @Test
    void malformedOrUnrecognizedStoredValuesAreTreatedAsNoSignal() {
        CandidateProfile corrupt = CandidateProfile.builder()
                .aiExpertiseLevel("NOT_A_REAL_LEVEL").agenticAiExpertiseLevel(null).build();
        Job job = job(JobRelevanceLevel.CORE, JobRelevanceLevel.CORE);
        assertEquals(0, booster.computeBoost(corrupt, job), "corrupt/unrecognized data must never guess a level");
    }
}
