package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.CandidateProfile;
import ai.careerpilot.domain.Job;
import ai.careerpilot.jobdiscovery.JobScoring.ScoreBreakdown;
import ai.careerpilot.service.profile.AiExpertiseLevel;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 8 — Career Intelligence roadmap. {@link MatchingDecisionService} is read-side,
 * explanation-only: these tests pin the four {@link CareerDirection} outcomes, skill-gap/
 * transferable-skill/strength derivation, deterministic explanation text, and — most
 * importantly — that nothing here ever re-scores or persists anything.
 */
class MatchingDecisionServiceTest {

    private final MatchingDecisionService service =
            new MatchingDecisionService(new AiAlignmentBooster(true), new CareerDirectionClassifier());

    private Job job(String aiRelevance, String agenticRelevance) {
        return Job.builder().title("Job").aiRelevance(aiRelevance).agenticAiRelevance(agenticRelevance).build();
    }

    private CandidateProfile profile(AiExpertiseLevel ai, AiExpertiseLevel agentic) {
        return CandidateProfile.builder()
                .aiExpertiseLevel(ai == null ? null : ai.name())
                .agenticAiExpertiseLevel(agentic == null ? null : agentic.name())
                .build();
    }

    private ScoreBreakdown breakdown(int role, int skills, int experience, int location, int visa) {
        return new ScoreBreakdown(skills, experience, role, location, 0, visa, 0, 0);
    }

    @Test
    void strongRoleAndStrongAiIsDirectFit() {
        MatchingDecision d = service.build(job("CORE", "NONE"), breakdown(80, 80, 80, 80, 100),
                List.of("java"), List.of(), profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.NONE));
        assertEquals(CareerDirection.DIRECT_FIT, d.careerDirection());
    }

    @Test
    void strongRoleWeakAiIsAdjacentFit() {
        MatchingDecision d = service.build(job("NONE", "NONE"), breakdown(80, 80, 80, 80, 100),
                List.of("java"), List.of(), profile(AiExpertiseLevel.NONE, AiExpertiseLevel.NONE));
        assertEquals(CareerDirection.ADJACENT_FIT, d.careerDirection());
    }

    @Test
    void weakRoleStrongAiIsCareerTransitionOpportunity() {
        MatchingDecision d = service.build(job("NONE", "CORE"), breakdown(20, 20, 20, 20, 100),
                List.of("aws"), List.of("python"), profile(AiExpertiseLevel.NONE, AiExpertiseLevel.EXPERT));
        assertEquals(CareerDirection.CAREER_TRANSITION_OPPORTUNITY, d.careerDirection());
    }

    @Test
    void weakRoleWeakAiIsStretch() {
        MatchingDecision d = service.build(job("NONE", "NONE"), breakdown(20, 20, 20, 20, 100),
                List.of(), List.of("python"), profile(AiExpertiseLevel.NONE, AiExpertiseLevel.NONE));
        assertEquals(CareerDirection.STRETCH, d.careerDirection());
    }

    @Test
    void strongAgenticOverlapWithWeakRoleProducesTransitionDirection() {
        MatchingDecision d = service.build(job("NONE", "CORE"), breakdown(30, 30, 30, 30, 100),
                List.of("langgraph"), List.of(), profile(AiExpertiseLevel.NONE, AiExpertiseLevel.EXPERT));
        assertEquals(CareerDirection.CAREER_TRANSITION_OPPORTUNITY, d.careerDirection());
        assertTrue(d.agenticAiMatch() > 0);
    }

    @Test
    void strongRoleAndStrongAiTogetherIsDirectFit() {
        MatchingDecision d = service.build(job("CORE", "CORE"), breakdown(90, 90, 90, 90, 100),
                List.of("java", "langgraph"), List.of(), profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.EXPERT));
        assertEquals(CareerDirection.DIRECT_FIT, d.careerDirection());
    }

    @Test
    void skillGapsComeDirectlyFromMissingSkills() {
        MatchingDecision d = service.build(job("NONE", "NONE"), breakdown(80, 80, 80, 80, 100),
                List.of("java"), List.of("python", "kubernetes"), profile(AiExpertiseLevel.NONE, AiExpertiseLevel.NONE));
        assertEquals(List.of("python", "kubernetes"), d.skillGaps());
    }

    @Test
    void transferableSkillsOnlyPopulatedOnTransitionOrAdjacentDirection() {
        MatchingDecision transition = service.build(job("NONE", "CORE"), breakdown(20, 20, 20, 20, 100),
                List.of("aws", "kubernetes"), List.of("python"), profile(AiExpertiseLevel.NONE, AiExpertiseLevel.EXPERT));
        assertEquals(List.of("aws", "kubernetes"), transition.transferableSkills());

        MatchingDecision direct = service.build(job("CORE", "NONE"), breakdown(90, 90, 90, 90, 100),
                List.of("java"), List.of(), profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.NONE));
        assertEquals(CareerDirection.DIRECT_FIT, direct.careerDirection());
        assertTrue(direct.transferableSkills().isEmpty(), "a direct fit isn't a transition — nothing to label transferable");
    }

    @Test
    void strengthsComeDirectlyFromMatchedSkills() {
        MatchingDecision d = service.build(job("NONE", "NONE"), breakdown(80, 80, 80, 80, 100),
                List.of("java", "spring boot"), List.of(), profile(AiExpertiseLevel.NONE, AiExpertiseLevel.NONE));
        assertEquals(List.of("java", "spring boot"), d.strengths());
    }

    @Test
    void explanationIsDeterministicForIdenticalInputs() {
        Job j = job("CORE", "NONE");
        ScoreBreakdown b = breakdown(80, 80, 80, 80, 100);
        CandidateProfile p = profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.NONE);
        String e1 = service.build(j, b, List.of("java"), List.of(), p).explanation();
        String e2 = service.build(j, b, List.of("java"), List.of(), p).explanation();
        assertEquals(e1, e2);
        assertTrue(e1.contains("java"));
    }

    @Test
    void explanationMentionsTransitionOpportunityWhenApplicable() {
        MatchingDecision d = service.build(job("NONE", "CORE"), breakdown(20, 20, 20, 20, 100),
                List.of("aws"), List.of("python"), profile(AiExpertiseLevel.NONE, AiExpertiseLevel.EXPERT));
        assertTrue(d.explanation().toLowerCase().contains("transition"));
    }

    // ── This class never re-scores, never persists ──────────────────────────────────

    @Test
    void neverModifiesTheInputScoreBreakdownValues() {
        ScoreBreakdown b = breakdown(55, 60, 65, 70, 100);
        MatchingDecision d = service.build(job("NONE", "NONE"), b, List.of(), List.of(), null);
        assertEquals(b.role(), d.roleMatch());
        assertEquals(b.skills(), d.technologyMatch());
        assertEquals(b.experience(), d.experienceMatch());
        assertEquals(b.location(), d.locationMatch());
        assertEquals(b.visa(), d.visaMatch());
    }

    @Test
    void seniorityMatchAliasesExperienceMatchByDesign() {
        MatchingDecision d = service.build(job("NONE", "NONE"), breakdown(50, 50, 42, 50, 100),
                List.of(), List.of(), null);
        assertEquals(d.experienceMatch(), d.seniorityMatch());
    }

    @Test
    void cloudMatchIsHonestlyZeroNeverFabricated() {
        MatchingDecision d = service.build(job("CORE", "CORE"), breakdown(90, 90, 90, 90, 100),
                List.of(), List.of(), profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.EXPERT));
        assertEquals(0, d.cloudMatch());
    }

    // ── Null/missing intelligence handled safely ─────────────────────────────────────

    @Test
    void nullBreakdownProducesASafeEmptyDecision() {
        MatchingDecision d = service.build(job("NONE", "NONE"), null, null, null, null);
        assertEquals(0, d.roleMatch());
        assertEquals(CareerDirection.STRETCH, d.careerDirection());
        assertTrue(d.strengths().isEmpty());
        assertNotNull(d.explanation());
    }

    @Test
    void nullJobProducesASafeEmptyDecision() {
        MatchingDecision d = service.build(null, breakdown(50, 50, 50, 50, 100), List.of("java"), List.of(), null);
        assertEquals(CareerDirection.STRETCH, d.careerDirection());
    }

    @Test
    void nullCandidateProfileNeverThrowsAndNeverProducesAiOverlap() {
        MatchingDecision d = service.build(job("CORE", "CORE"), breakdown(90, 90, 90, 90, 100),
                List.of("java"), List.of(), null);
        assertEquals(0, d.aiMlMatch());
        assertEquals(0, d.agenticAiMatch());
    }

    // ── International job compatibility (no special-casing needed) ──────────────────

    @Test
    void worksIdenticallyForAnInternationalJob() {
        Job intlJob = Job.builder().title("Senior AI Engineer").country("Germany")
                .aiRelevance("CORE").agenticAiRelevance("NONE").build();
        MatchingDecision d = service.build(intlJob, breakdown(85, 85, 85, 85, 60),
                List.of("llm"), List.of(), profile(AiExpertiseLevel.EXPERT, AiExpertiseLevel.NONE));
        assertEquals(CareerDirection.DIRECT_FIT, d.careerDirection());
        assertEquals(60, d.visaMatch());
    }
}
