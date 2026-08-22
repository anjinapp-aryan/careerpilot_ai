package ai.careerpilot.service.profile;

/**
 * Summary AI/Agentic-AI expertise level — Phase 2 of the Career Intelligence roadmap. Ordinal
 * order (NONE &lt; FAMILIAR &lt; PRACTITIONER &lt; EXPERT) is load-bearing: {@link
 * AiExpertiseClassifier} picks the maximum level across a candidate's evidence by ordinal
 * comparison. Never assigned directly by an LLM — always derived deterministically.
 */
public enum AiExpertiseLevel {
    NONE, FAMILIAR, PRACTITIONER, EXPERT
}
