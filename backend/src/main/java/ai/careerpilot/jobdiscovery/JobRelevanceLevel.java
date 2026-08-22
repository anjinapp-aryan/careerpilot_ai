package ai.careerpilot.jobdiscovery;

/**
 * Phase 4 — Career Intelligence roadmap. How centrally a {@link ai.careerpilot.domain.Job} is
 * about a given {@code TechnologyDomain} (AI_ML or AGENTIC_AI), derived deterministically by
 * {@link JobIntelligenceClassifier} from {@link StructuredSkillExtractor}'s already-computed
 * match list — never guessed, never LLM-assigned.
 */
public enum JobRelevanceLevel {
    NONE, MENTIONED, RELEVANT, CORE
}
