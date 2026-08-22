package ai.careerpilot.jobdiscovery;

import ai.careerpilot.jobdiscovery.StructuredSkill.Source;
import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 3 — Career Intelligence roadmap. Pins the canonicalization/dedup rule: a legacy {@code
 * JobScoring.SKILL_VOCABULARY} hit that is itself one of {@link TechnologyTaxonomy}'s own aliases
 * must appear exactly once, sourced from the taxonomy — never twice.
 */
class StructuredSkillExtractorTest {

    private final JobTaxonomy taxonomy = new JobTaxonomy();
    private final JobScoring scoring = new JobScoring(taxonomy);
    private final TechnologyTaxonomy technologyTaxonomy = new TechnologyTaxonomy();
    private final StructuredSkillExtractor extractor = new StructuredSkillExtractor(scoring, technologyTaxonomy);

    private long countByCanonicalNameIgnoreCase(List<StructuredSkill> skills, String name) {
        return skills.stream().filter(s -> s.canonicalName().equalsIgnoreCase(name)).count();
    }

    // ── Dedup — the core Phase 3 requirement ────────────────────────────────────────

    @Test
    void ragProducesExactlyOneStructuredSkillNotTwo() {
        List<StructuredSkill> skills = extractor.extract("Built a Retrieval Augmented Generation (RAG) pipeline");
        assertEquals(1, countByCanonicalNameIgnoreCase(skills, "RAG"),
                "RAG must appear once — the taxonomy entry, not also the legacy phrase hit");
        StructuredSkill rag = skills.stream().filter(s -> s.canonicalName().equalsIgnoreCase("RAG")).findFirst().orElseThrow();
        assertEquals(Source.TECHNOLOGY_TAXONOMY, rag.source());
        assertEquals(TechnologyDomain.AGENTIC_AI, rag.domain());
    }

    @Test
    void langGraphProducesExactlyOneStructuredSkill() {
        List<StructuredSkill> skills = extractor.extract("Senior engineer building agents with LangGraph");
        assertEquals(1, countByCanonicalNameIgnoreCase(skills, "LangGraph"));
        StructuredSkill lg = skills.stream().filter(s -> s.canonicalName().equalsIgnoreCase("LangGraph")).findFirst().orElseThrow();
        assertEquals(Source.TECHNOLOGY_TAXONOMY, lg.source());
        assertEquals("frameworks", lg.category());
    }

    @Test
    void aiAgenticAliasesCollapseToTheCanonicalTechnology() {
        // "generative ai" is both a JobScoring.SKILL_VOCABULARY phrase (Phase 1) AND a
        // TechnologyTaxonomy alias for canonical "Generative AI" — must collapse to one.
        List<StructuredSkill> skills = extractor.extract("Building Generative AI applications");
        assertEquals(1, countByCanonicalNameIgnoreCase(skills, "Generative AI"));
    }

    @Test
    void modelContextProtocolCollapsesToCanonicalMcp() {
        List<StructuredSkill> skills = extractor.extract("Experience with Model Context Protocol tool servers");
        assertEquals(1, countByCanonicalNameIgnoreCase(skills, "MCP"));
        StructuredSkill mcp = skills.stream().filter(s -> s.canonicalName().equalsIgnoreCase("MCP")).findFirst().orElseThrow();
        assertEquals(Source.TECHNOLOGY_TAXONOMY, mcp.source());
    }

    @Test
    void caseDifferencesDoNotCreateDuplicates() {
        List<StructuredSkill> skills = extractor.extract("LANGGRAPH and langgraph and LangGraph all mentioned once conceptually");
        assertEquals(1, countByCanonicalNameIgnoreCase(skills, "LangGraph"));
    }

    // ── Preserve useful distinctions — alias dedup, not semantic merging ────────────

    @Test
    void unrelatedLegacySkillsRemainIntact() {
        List<StructuredSkill> skills = extractor.extract("Java, Spring Boot, Kubernetes, PostgreSQL developer");
        assertTrue(skills.stream().anyMatch(s -> s.canonicalName().equals("java") && s.source() == Source.SKILL_VOCABULARY));
        assertTrue(skills.stream().anyMatch(s -> s.canonicalName().equals("spring boot") && s.source() == Source.SKILL_VOCABULARY));
        assertTrue(skills.stream().anyMatch(s -> s.canonicalName().equals("kubernetes") && s.source() == Source.SKILL_VOCABULARY));
        // None of these are TechnologyTaxonomy aliases — dedup must not touch them.
        skills.forEach(s -> assertNull(s.domain(), s.canonicalName() + " is a generic skill, must not gain a fabricated domain"));
    }

    @Test
    void doesNotOverNormalizeSimilarlySpelledUnrelatedTerms() {
        // "AI" (bare) is a taxonomy alias but is NOT in JobScoring.SKILL_VOCABULARY at all (Phase 1
        // deliberately excluded it) — this pins that unrelated legacy terms are never fuzzy-matched
        // against it just because they share letters.
        List<StructuredSkill> skills = extractor.extract("Java, Spring Boot, Kubernetes developer");
        assertTrue(skills.stream().noneMatch(s -> s.canonicalName().equalsIgnoreCase("AI")));
    }

    @Test
    void awsBedrockNeverBecomesBareBedrock() {
        List<StructuredSkill> skills = extractor.extract("Deployed models on AWS Bedrock in production");
        assertTrue(skills.stream().anyMatch(s -> s.canonicalName().equals("AWS Bedrock")));
        assertTrue(skills.stream().noneMatch(s -> s.canonicalName().equalsIgnoreCase("Bedrock")));

        List<StructuredSkill> noPhrase = extractor.extract("The bedrock of our engineering culture");
        assertTrue(noPhrase.stream().noneMatch(s -> s.canonicalName().toLowerCase().contains("bedrock")));
    }

    // ── Null/blank safety ────────────────────────────────────────────────────────────

    @Test
    void nullAndBlankInputProduceEmptyList() {
        assertEquals(List.of(), extractor.extract(null));
        assertEquals(List.of(), extractor.extract(""));
        assertEquals(List.of(), extractor.extract("   "));
    }

    @Test
    void nonTechTextProducesEmptyList() {
        assertEquals(List.of(), extractor.extract("Retail store manager, customer service specialist"));
    }

    // ── Mixed job description — end-to-end shape ────────────────────────────────────

    @Test
    void mixedJobDescriptionProducesBothSourcesWithNoOverlap() {
        List<StructuredSkill> skills = extractor.extract(
                "Senior Java engineer with AWS and Kubernetes experience. "
                        + "Also built an Agentic AI platform using LangGraph and MCP for RAG-based retrieval.");

        long taxonomyCount = skills.stream().filter(s -> s.source() == Source.TECHNOLOGY_TAXONOMY).count();
        long vocabCount = skills.stream().filter(s -> s.source() == Source.SKILL_VOCABULARY).count();
        assertTrue(taxonomyCount >= 4, "expected LangGraph/MCP/RAG/Agentic AI from the taxonomy");
        assertTrue(vocabCount >= 3, "expected java/aws/kubernetes from the legacy vocabulary");

        // No canonical name appears more than once across the whole combined list.
        long distinctNames = skills.stream().map(s -> s.canonicalName().toLowerCase()).distinct().count();
        assertEquals(skills.size(), distinctNames, "no canonical name should repeat");
    }
}
