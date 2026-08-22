package ai.careerpilot.jobdiscovery;

import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 4 — Career Intelligence roadmap. Pure unit tests for the deterministic job-intelligence
 * rollup, isolated from persistence and ingestion (both covered in {@link
 * JobIntelligenceBackfillServiceTest} and {@link JobScoringTest}'s normalizer tests).
 */
class JobIntelligenceClassifierTest {

    private final JobIntelligenceClassifier classifier = new JobIntelligenceClassifier();

    private StructuredSkill skill(String name, TechnologyDomain domain) {
        return new StructuredSkill(name, "category", domain, StructuredSkill.Source.TECHNOLOGY_TAXONOMY);
    }

    private StructuredSkill legacy(String name) {
        return new StructuredSkill(name, null, null, StructuredSkill.Source.SKILL_VOCABULARY);
    }

    @Test
    void aiOnlyJobClassifiesAiCoreAndAgenticNone() {
        // Title carries an AI_ML match → CORE for AI, no AGENTIC_AI evidence at all → NONE.
        List<StructuredSkill> full = List.of(skill("LLM", TechnologyDomain.AI_ML), legacy("java"));
        List<StructuredSkill> title = List.of(skill("LLM", TechnologyDomain.AI_ML));
        JobIntelligence intel = classifier.classify(full, title);

        assertEquals(JobRelevanceLevel.CORE, intel.aiRelevance());
        assertEquals(JobRelevanceLevel.NONE, intel.agenticAiRelevance());
        assertTrue(intel.techDomains().contains(TechnologyDomain.AI_ML));
        assertFalse(intel.techDomains().contains(TechnologyDomain.AGENTIC_AI));
    }

    @Test
    void agenticOnlyJobClassifiesAgenticCoreAndAiNone() {
        List<StructuredSkill> full = List.of(skill("LangGraph", TechnologyDomain.AGENTIC_AI));
        List<StructuredSkill> title = List.of(skill("LangGraph", TechnologyDomain.AGENTIC_AI));
        JobIntelligence intel = classifier.classify(full, title);

        assertEquals(JobRelevanceLevel.NONE, intel.aiRelevance());
        assertEquals(JobRelevanceLevel.CORE, intel.agenticAiRelevance());
    }

    @Test
    void aiAndAgenticJobClassifiesBothIndependently() {
        List<StructuredSkill> full = List.of(
                skill("LLM", TechnologyDomain.AI_ML), skill("RAG", TechnologyDomain.AI_ML),
                skill("LangGraph", TechnologyDomain.AGENTIC_AI));
        // Neither domain is in the title this time — falls to match-count rules.
        JobIntelligence intel = classifier.classify(full, List.of());

        assertEquals(JobRelevanceLevel.RELEVANT, intel.aiRelevance(), "2 AI_ML matches, no title hit → RELEVANT");
        assertEquals(JobRelevanceLevel.MENTIONED, intel.agenticAiRelevance(), "1 AGENTIC_AI match, no title hit → MENTIONED");
        assertEquals(2, intel.techDomains().size());
    }

    @Test
    void ordinaryJavaSpringAwsJobHasNoAiRelevance() {
        List<StructuredSkill> full = List.of(legacy("java"), legacy("spring boot"), legacy("aws"), legacy("kubernetes"));
        JobIntelligence intel = classifier.classify(full, List.of(legacy("java")));

        assertEquals(JobRelevanceLevel.NONE, intel.aiRelevance());
        assertEquals(JobRelevanceLevel.NONE, intel.agenticAiRelevance());
        assertTrue(intel.techDomains().isEmpty());
    }

    @Test
    void noMatchingTaxonomyProducesNoneForBothDomains() {
        JobIntelligence intel = classifier.classify(List.of(), List.of());
        assertEquals(JobIntelligence.empty(), intel);
    }

    @Test
    void threeOrMoreMatchesReachCoreEvenWithoutATitleHit() {
        List<StructuredSkill> full = List.of(
                skill("LLM", TechnologyDomain.AI_ML), skill("MLOps", TechnologyDomain.AI_ML),
                skill("Generative AI", TechnologyDomain.AI_ML));
        JobIntelligence intel = classifier.classify(full, List.of());
        assertEquals(JobRelevanceLevel.CORE, intel.aiRelevance());
    }

    @Test
    void oneMatchWithoutTitleHitIsOnlyMentioned() {
        List<StructuredSkill> full = List.of(skill("MCP", TechnologyDomain.AGENTIC_AI));
        JobIntelligence intel = classifier.classify(full, List.of());
        assertEquals(JobRelevanceLevel.MENTIONED, intel.agenticAiRelevance());
    }

    @Test
    void nullListsAreHandledSafely() {
        JobIntelligence intel = classifier.classify(null, null);
        assertEquals(JobIntelligence.empty(), intel);
    }

    @Test
    void entriesWithNullDomainNeverContributeToTechDomainsOrRelevance() {
        List<StructuredSkill> full = List.of(legacy("java"), legacy("spring boot"));
        JobIntelligence intel = classifier.classify(full, List.of());
        assertTrue(intel.techDomains().isEmpty());
        assertEquals(JobRelevanceLevel.NONE, intel.aiRelevance());
        assertEquals(JobRelevanceLevel.NONE, intel.agenticAiRelevance());
    }
}
