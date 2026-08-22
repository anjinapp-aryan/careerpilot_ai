package ai.careerpilot.api.dto;

import ai.careerpilot.domain.Job;
import ai.careerpilot.jobdiscovery.JobScoring.ScoreBreakdown;
import ai.careerpilot.jobdiscovery.MatchingDecision;

import java.util.List;

/** Response shapes for the Stage 1 Recommended Jobs tab. */
public final class JobRecommendationDtos {

    private JobRecommendationDtos() {}

    /** Lightweight candidate snapshot derived from the user's latest workflow run. */
    public record CandidateProfileSummary(
            Integer yearsExperience,
            String currentTitle,
            List<String> topSkills,
            List<String> preferredRoles,
            Integer resumeScore) {}

    /**
     * A ranked job. {@code confidenceLevel}, {@code scoreBreakdown} and {@code category} are
     * nullable so the legacy on-the-fly path (no v2 data) serializes the same shape as before —
     * existing clients ignore the new fields. {@code category} is non-null only when
     * {@code JOB_AUTO_CATEGORIZATION_ENABLED} is on (Phase 2B-1).
     */
    public record RecommendedJob(
            Job job,
            int matchScore,
            List<String> matchedSkills,
            List<String> missingSkills,
            String confidenceLevel,
            ScoreBreakdown scoreBreakdown,
            String category,
            String priority,
            Integer priorityScore,
            Boolean mustApply,
            String atsPlatform,
            String freshness,
            // ── International Job Discovery Phase 2 — additive, all nullable, all honestly-omitted
            // rather than guessed when the underlying data/flag isn't there ──
            String searchPriority,
            String candidateCountryFit,
            String industryFit,
            Integer languageFriendlyScore,
            // ── Phase 8 — additive, explanation-only. Null unless jobs.matching.explanation.enabled
            // is on AND the underlying ScoreBreakdown exists (never a fabricated decision) ──
            MatchingDecision matchingDecision) {

        /**
         * Backward-compatible constructor preserving the pre-Phase-8 16-arg shape — every prior
         * call site keeps compiling and serializing exactly as before, with {@code matchingDecision}
         * defaulting to {@code null} (not computed) rather than a guess.
         */
        public RecommendedJob(Job job, int matchScore, List<String> matchedSkills, List<String> missingSkills,
                              String confidenceLevel, ScoreBreakdown scoreBreakdown, String category,
                              String priority, Integer priorityScore, Boolean mustApply, String atsPlatform,
                              String freshness, String searchPriority, String candidateCountryFit,
                              String industryFit, Integer languageFriendlyScore) {
            this(job, matchScore, matchedSkills, missingSkills, confidenceLevel, scoreBreakdown, category,
                    priority, priorityScore, mustApply, atsPlatform, freshness, searchPriority, candidateCountryFit,
                    industryFit, languageFriendlyScore, null);
        }

        /**
         * Backward-compatible constructor preserving the pre-existing 12-arg shape (post-freshness)
         * — every prior call site keeps compiling and serializing exactly as before, with the four
         * Phase 2 fields defaulting to {@code null} (not computed) rather than a guess.
         */
        public RecommendedJob(Job job, int matchScore, List<String> matchedSkills, List<String> missingSkills,
                              String confidenceLevel, ScoreBreakdown scoreBreakdown, String category,
                              String priority, Integer priorityScore, Boolean mustApply, String atsPlatform,
                              String freshness) {
            this(job, matchScore, matchedSkills, missingSkills, confidenceLevel, scoreBreakdown, category,
                    priority, priorityScore, mustApply, atsPlatform, freshness, null, null, null, null, null);
        }

        /** Backward-compatible constructor preserving the pre-existing 11-arg shape (post-atsPlatform). */
        public RecommendedJob(Job job, int matchScore, List<String> matchedSkills, List<String> missingSkills,
                              String confidenceLevel, ScoreBreakdown scoreBreakdown, String category,
                              String priority, Integer priorityScore, Boolean mustApply, String atsPlatform) {
            this(job, matchScore, matchedSkills, missingSkills, confidenceLevel, scoreBreakdown, category,
                    priority, priorityScore, mustApply, atsPlatform, null);
        }

        /** Backward-compatible constructor preserving the pre-existing 10-arg shape. */
        public RecommendedJob(Job job, int matchScore, List<String> matchedSkills, List<String> missingSkills,
                              String confidenceLevel, ScoreBreakdown scoreBreakdown, String category,
                              String priority, Integer priorityScore, Boolean mustApply) {
            this(job, matchScore, matchedSkills, missingSkills, confidenceLevel, scoreBreakdown, category,
                    priority, priorityScore, mustApply, null, null);
        }

        /** Backward-compatible constructor for the legacy (no breakdown/confidence) path. */
        public RecommendedJob(Job job, int matchScore, List<String> matchedSkills, List<String> missingSkills) {
            this(job, matchScore, matchedSkills, missingSkills, null, null, null, null, null, null, null, null);
        }

        /** Backward-compatible constructor for the v2 path that predates categorization. */
        public RecommendedJob(Job job, int matchScore, List<String> matchedSkills, List<String> missingSkills,
                              String confidenceLevel, ScoreBreakdown scoreBreakdown) {
            this(job, matchScore, matchedSkills, missingSkills, confidenceLevel, scoreBreakdown, null, null, null, null, null, null);
        }

        /** Backward-compatible constructor for the 2B-1 path (category, no priority/must-apply). */
        public RecommendedJob(Job job, int matchScore, List<String> matchedSkills, List<String> missingSkills,
                              String confidenceLevel, ScoreBreakdown scoreBreakdown, String category) {
            this(job, matchScore, matchedSkills, missingSkills, confidenceLevel, scoreBreakdown, category, null, null, null, null, null);
        }
    }

    /**
     * {@code profile} is null when the user has not run the AI workflow yet. {@code page}/{@code size}/
     * {@code total}/{@code hasMore} are additive pagination metadata — existing clients that only read
     * {@code profile} + {@code jobs} are unaffected.
     */
    public record RecommendedJobsResponse(
            CandidateProfileSummary profile,
            List<RecommendedJob> jobs,
            int page,
            int size,
            int total,
            boolean hasMore) {

        /** Backward-compatible constructor (no pagination metadata). */
        public RecommendedJobsResponse(CandidateProfileSummary profile, List<RecommendedJob> jobs) {
            this(profile, jobs, 0, jobs == null ? 0 : jobs.size(), jobs == null ? 0 : jobs.size(), false);
        }
    }
}
