package ai.careerpilot.service.profile;

import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Pure, deterministic rollup from LLM-extracted {@link AiEvidenceEntry} evidence to a summary
 * {@link AiExpertiseLevel} — the "Java deterministically derives expertise level" half of the
 * Phase 2 evidence-classified candidate AI/Agentic expertise model. No I/O, no LLM call, no
 * randomness. An LLM-reported expertise level is never trusted directly anywhere in this class or
 * its caller — only the fixed {@code verbSignal → level} mapping below decides the result.
 *
 * <p>{@code aiExpertiseLevel} is the maximum level across evidence tagged {@link
 * TechnologyDomain#AI_ML}; {@code agenticAiExpertiseLevel} is the maximum across {@link
 * TechnologyDomain#AGENTIC_AI}. The two are computed independently — strong evidence in one domain
 * never influences the other.
 */
@Component
public class AiExpertiseClassifier {

    public record Classification(AiExpertiseLevel aiExpertiseLevel, AiExpertiseLevel agenticAiExpertiseLevel) {}

    public Classification classify(List<AiEvidenceEntry> evidence) {
        return new Classification(
                maxLevel(evidence, TechnologyDomain.AI_ML),
                maxLevel(evidence, TechnologyDomain.AGENTIC_AI));
    }

    private static AiExpertiseLevel maxLevel(List<AiEvidenceEntry> evidence, TechnologyDomain domain) {
        if (evidence == null) return AiExpertiseLevel.NONE;
        AiExpertiseLevel max = AiExpertiseLevel.NONE;
        for (AiEvidenceEntry e : evidence) {
            // Safe fallback: a malformed/incomplete entry (null domain/verbSignal, ungrounded
            // quote) contributes nothing — it can never push the result toward EXPERT by accident.
            if (e == null || e.domain() != domain || e.verbSignal() == null) continue;
            if (e.evidenceQuote() == null || e.evidenceQuote().isBlank()) continue;
            AiExpertiseLevel level = levelFor(e.verbSignal());
            if (level.ordinal() > max.ordinal()) max = level;
        }
        return max;
    }

    private static AiExpertiseLevel levelFor(AiEvidenceEntry.VerbSignal v) {
        return switch (v) {
            case MENTIONED -> AiExpertiseLevel.FAMILIAR;
            case USED, BUILT -> AiExpertiseLevel.PRACTITIONER;
            case ARCHITECTED -> AiExpertiseLevel.EXPERT;
        };
    }
}
