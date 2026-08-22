package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.CandidateProfile;
import ai.careerpilot.domain.Job;
import ai.careerpilot.jobdiscovery.JobScoring.ScoreBreakdown;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Phase 8 — Career Intelligence roadmap. Builds {@link MatchingDecision} purely from
 * already-computed, already-persisted signals: {@code scoreV2}'s own {@link ScoreBreakdown}
 * (persisted on {@code JobRecommendation}), the matched/missing skill lists {@code scoreV2}
 * already produces, and the AI/Agentic overlap rule {@link AiAlignmentBooster} already computes
 * and has tested (Phase 5). No new classification, no new scoring, no re-derivation of anything
 * that already exists — this class is a pure assembler/formatter.
 */
@Component
public class MatchingDecisionService {

    /** {@code scoreV2} scale is 0-100; a sub-score at or above this is treated as "strong" for {@link CareerDirection}. */
    private static final int STRONG_THRESHOLD = 60;
    private static final int MAX_RAW_OVERLAP = 6; // AiAlignmentBooster's own per-domain ceiling (EXPERT x CORE x 2)

    private final AiAlignmentBooster aiAlignmentBooster;
    private final CareerDirectionClassifier careerDirectionClassifier;

    public MatchingDecisionService(AiAlignmentBooster aiAlignmentBooster, CareerDirectionClassifier careerDirectionClassifier) {
        this.aiAlignmentBooster = aiAlignmentBooster;
        this.careerDirectionClassifier = careerDirectionClassifier;
    }

    public MatchingDecision build(Job job, ScoreBreakdown breakdown, List<String> matchedSkills,
                                  List<String> missingSkills, CandidateProfile profile) {
        List<String> strengths = matchedSkills == null ? List.of() : matchedSkills;
        List<String> gaps = missingSkills == null ? List.of() : missingSkills;

        if (job == null || breakdown == null) {
            return new MatchingDecision(0, 0, 0, 0, 0, 0, 0, 0, 0,
                    CareerDirection.STRETCH, strengths, gaps, List.of(),
                    "No verified match intelligence available for this job yet.");
        }

        int roleMatch = breakdown.role();
        int technologyMatch = breakdown.skills();
        int experienceMatch = breakdown.experience();
        int locationMatch = breakdown.location();
        int visaMatch = breakdown.visa();
        int cloudMatch = 0; // honest "not computed" — see MatchingDecision's own javadoc

        int aiMlMatch = scaleOverlap(aiAlignmentBooster.rawDomainOverlap(
                profile == null ? null : profile.getAiExpertiseLevel(), job.getAiRelevance()));
        int agenticAiMatch = scaleOverlap(aiAlignmentBooster.rawDomainOverlap(
                profile == null ? null : profile.getAgenticAiExpertiseLevel(), job.getAgenticAiRelevance()));

        boolean strongRole = roleMatch >= STRONG_THRESHOLD;
        boolean strongAiDomain = aiMlMatch >= 50 || agenticAiMatch >= 50;
        CareerDirection direction = careerDirectionClassifier.classify(strongRole, strongAiDomain);

        // Transferable skills are the same verified overlap as "strengths" — relabeled only when a
        // real gap is being bridged (transition/adjacent), never a fabricated relationship.
        List<String> transferable = (direction == CareerDirection.CAREER_TRANSITION_OPPORTUNITY
                || direction == CareerDirection.ADJACENT_FIT) ? strengths : List.of();

        String explanation = buildExplanation(direction, strengths, gaps, transferable, strongAiDomain);

        return new MatchingDecision(roleMatch, technologyMatch, aiMlMatch, agenticAiMatch, cloudMatch,
                experienceMatch, experienceMatch, locationMatch, visaMatch, direction, strengths, gaps, transferable, explanation);
    }

    private static int scaleOverlap(int rawOverlap) {
        return Math.round(rawOverlap * 100f / MAX_RAW_OVERLAP);
    }

    private static String buildExplanation(CareerDirection direction, List<String> strengths,
                                           List<String> gaps, List<String> transferable, boolean strongAiDomain) {
        StringBuilder sb = new StringBuilder();
        if (!strengths.isEmpty()) {
            sb.append("Strong alignment on ").append(String.join(", ", strengths)).append(".");
        } else {
            sb.append("No verified skill overlap found for this job.");
        }
        if (!gaps.isEmpty()) {
            sb.append(" Main gap: ").append(String.join(", ", gaps)).append(".");
        }
        if (!transferable.isEmpty()) {
            sb.append(" Transfers: ").append(String.join(", ", transferable)).append(".");
        }
        if (direction == CareerDirection.CAREER_TRANSITION_OPPORTUNITY) {
            sb.append(" Potential career-transition opportunity: strong AI/Agentic alignment despite a weaker role match.");
        } else if (direction == CareerDirection.STRETCH && strongAiDomain) {
            sb.append(" Stretch role — meaningful gaps beyond AI/Agentic alignment alone.");
        }
        return sb.toString();
    }
}
