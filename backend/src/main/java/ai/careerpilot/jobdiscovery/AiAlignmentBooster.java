package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.CandidateProfile;
import ai.careerpilot.domain.Job;
import ai.careerpilot.service.profile.AiExpertiseLevel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Phase 5 — Career Intelligence roadmap. The fifth link in {@code JobMatchingService}'s existing
 * bounded-booster chain, same shape and clamping as {@code LearningRecommendationBooster}/{@code
 * CompanyKnowledgeBooster}/{@code CareerMemoryBooster}/{@code ProductionIntelligenceBooster}: an
 * external, additive, hard-capped adjustment on top of an already-computed {@code
 * JobScoring.scoreV2} result — never a modification to {@code scoreV2} or {@code
 * InternationalJobScoring} themselves, never a second scoring engine.
 *
 * <p><b>Genuine overlap only.</b> Rewards Phase 2's evidence-classified candidate AI/Agentic
 * expertise ({@link AiExpertiseLevel}) against Phase 4's persisted job relevance ({@link
 * JobRelevanceLevel}) — both must be non-{@code NONE} for a domain to contribute anything. An
 * EXPERT candidate against a job with {@code aiRelevance=NONE} (an ordinary Java/Spring role with
 * no AI/ML content at all) always scores {@code 0} — AI expertise alone can never generate a
 * boost.
 *
 * <p><b>No negative penalty, deliberately.</b> A candidate with no AI evidence applying to an
 * AI-relevant job already has that gap priced into {@code scoreV2}'s own 40%-weighted skill
 * score — this booster only rewards evidence {@code scoreV2}'s flat skill matching can't fully
 * credit (a classified expertise <i>level</i>, not just a keyword hit). A second, separate
 * penalty for the same missing signal would double-count it. There is also no product signal
 * anywhere in this codebase for "penalize a candidate for not being an AI specialist" — every
 * other booster's negative case (company-knowledge, career-memory) penalizes a <i>learned
 * failure pattern</i>, not the mere absence of an unrelated skill. The range is therefore {@code
 * 0 → +8}, not {@code -8 → +8}.
 *
 * <p><b>Hard cap enforced in code</b>: {@link #computeBoost} clamps its result to {@code [0,
 * MAX_BOOST]} unconditionally, regardless of what the underlying formula computes — the cap is
 * not a convention callers must respect, it is structurally impossible to exceed.
 */
@Component
public class AiAlignmentBooster {

    /** Hard maximum contribution — enforced by {@link #computeBoost}'s own clamp, not by convention. */
    public static final int MAX_BOOST = 8;

    /** Per-domain-match scaling: min(candidateOrdinal, jobOrdinal) * this. 1..3 ordinals → 2..6 per domain. */
    private static final int PER_MATCH_SCALE = 2;

    private final boolean enabled;

    public AiAlignmentBooster(@Value("${jobs.matching.ai-alignment-boost.enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isActive() {
        return enabled;
    }

    /**
     * Bounded [0, {@value #MAX_BOOST}] boost from genuine candidate/job AI+Agentic overlap.
     * {@code null} profile or job → {@code 0}, never a guess.
     */
    public int computeBoost(CandidateProfile profile, Job job) {
        if (profile == null || job == null) return 0;
        int total = domainOverlap(profile.getAiExpertiseLevel(), job.getAiRelevance())
                + domainOverlap(profile.getAgenticAiExpertiseLevel(), job.getAgenticAiRelevance());
        return Math.max(0, Math.min(MAX_BOOST, total));
    }

    /**
     * One domain's contribution. Requires BOTH sides to carry genuine, non-NONE signal — this is
     * the "real overlap" guarantee: a candidate with evidence but a job with none (or vice versa)
     * contributes nothing.
     */
    /**
     * Phase 8 — exposes the same domain-overlap rule {@link #computeBoost} uses internally, for
     * {@code MatchingDecisionService}'s explanation-only {@code aiMlMatch}/{@code agenticAiMatch}
     * sub-scores. Deliberately the exact same computation, not a second implementation — reused,
     * never duplicated. Callers scale the raw {@code [0,6]} result to whatever display range they
     * need (e.g. 0-100); this method itself performs no scaling and never feeds ranking.
     */
    public int rawDomainOverlap(String candidateLevelName, String jobRelevanceName) {
        return domainOverlap(candidateLevelName, jobRelevanceName);
    }

    private static int domainOverlap(String candidateLevelName, String jobRelevanceName) {
        AiExpertiseLevel candidateLevel = parseOrNone(AiExpertiseLevel.class, candidateLevelName);
        if (candidateLevel == AiExpertiseLevel.NONE) return 0;

        JobRelevanceLevel jobRelevance = parseOrNone(JobRelevanceLevel.class, jobRelevanceName);
        if (jobRelevance == JobRelevanceLevel.NONE) return 0;

        return Math.min(candidateLevel.ordinal(), jobRelevance.ordinal()) * PER_MATCH_SCALE;
    }

    private static <E extends Enum<E>> E parseOrNone(Class<E> type, String name) {
        if (name == null) return Enum.valueOf(type, "NONE");
        try {
            return Enum.valueOf(type, name.trim());
        } catch (Exception e) {
            return Enum.valueOf(type, "NONE"); // unrecognized/corrupt value → treated as no signal, never guessed
        }
    }
}
