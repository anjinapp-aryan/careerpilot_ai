package ai.careerpilot.service.profile;

import java.math.BigDecimal;
import java.util.List;

/**
 * Typed result of the AI extraction over a resume — the resume-derived half of a
 * {@link ai.careerpilot.domain.CandidateProfile}. Validated before it ever reaches
 * persistence. Cached against the resume fingerprint so a preferences-only update can
 * re-merge without another LLM call.
 */
public record ResumeIntelligence(
        Integer yearsExperience,
        String currentRole,
        String seniority,
        List<String> skills,
        List<String> targetRoles,
        List<String> domains,
        List<String> languages,
        String profileSummary,
        BigDecimal confidenceScore,
        List<String> technologies,
        List<String> certifications,
        List<String> industries,
        Boolean leadershipExperience,
        Boolean cloudExpertise,
        List<String> careerGoals,
        /**
         * Phase 2 — raw, resume-grounded AI/Agentic-AI evidence extracted by the LLM. Always an
         * empty list when {@code candidate.ai-expertise.enabled} is off (the prompt never asks
         * for it, so the model never returns it). Never an expertise level itself — {@link
         * AiExpertiseClassifier} derives that deterministically from this list.
         */
        List<AiEvidenceEntry> aiEvidence) {

    /** Empty/unknown intelligence — used as a safe fallback, never persisted as a "success". */
    public static ResumeIntelligence empty() {
        return new ResumeIntelligence(null, null, null, List.of(), List.of(), List.of(), List.of(),
                null, BigDecimal.ZERO, List.of(), List.of(), List.of(), null, null, List.of(), List.of());
    }
}
