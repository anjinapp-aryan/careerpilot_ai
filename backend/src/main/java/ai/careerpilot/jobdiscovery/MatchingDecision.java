package ai.careerpilot.jobdiscovery;

import java.util.List;

/**
 * Phase 8 — Career Intelligence roadmap. Read-side, explanation-only. Computed on read by {@link
 * MatchingDecisionService} from already-persisted data ({@code JobRecommendation.scoreBreakdown}/
 * {@code matchingSkills}/{@code missingSkills}, {@code Job}'s Phase 4 intelligence, {@code
 * CandidateProfile}'s Phase 2 evidence) — never a second score, never persisted, never fed back
 * into {@code scoreV2}, any booster, or diversification.
 *
 * <p>{@code cloudMatch} is always {@code 0}: no CLOUD-domain classification exists anywhere in
 * this codebase yet (Phase 1's {@code TechnologyTaxonomy} deliberately left {@code
 * TechnologyDomain.CLOUD} unpopulated) — returning a real value here would be a fabrication, so
 * this field honestly reports "not computed" rather than guessing. {@code seniorityMatch} equals
 * {@code experienceMatch}: this codebase has exactly one experience/seniority signal in {@code
 * scoreV2} (title-derived seniority blended with years-of-experience), not two independent ones —
 * reusing rather than inventing a second dimension.
 */
public record MatchingDecision(
        int roleMatch,
        int technologyMatch,
        int aiMlMatch,
        int agenticAiMatch,
        int cloudMatch,
        int seniorityMatch,
        int experienceMatch,
        int locationMatch,
        int visaMatch,
        CareerDirection careerDirection,
        List<String> strengths,
        List<String> skillGaps,
        List<String> transferableSkills,
        String explanation) {
}
