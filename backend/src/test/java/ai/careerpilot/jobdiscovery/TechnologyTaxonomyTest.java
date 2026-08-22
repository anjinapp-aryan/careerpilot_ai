package ai.careerpilot.jobdiscovery;

import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 1 — Career Intelligence roadmap. Pins the exact positive/negative cases from the Phase 1
 * readiness review, plus the three deliberate false-positive exclusions (CV/API/SDK) documented in
 * {@link TechnologyTaxonomy}'s own class javadoc.
 */
class TechnologyTaxonomyTest {

    private final TechnologyTaxonomy taxonomy = new TechnologyTaxonomy();

    // ── Positive cases ───────────────────────────────────────────────────────────────

    @Test
    void seniorAiPlatformEngineerClassifiesAsAiMl() {
        Set<TechnologyDomain> domains = taxonomy.classifyDomains("Senior AI Platform Engineer");
        assertTrue(domains.contains(TechnologyDomain.AI_ML));
    }

    @Test
    void agenticAiEngineerLangGraphMcpClassifiesAsAgenticAndAiMl() {
        Set<TechnologyDomain> domains = taxonomy.classifyDomains("Agentic AI Engineer, LangGraph, MCP");
        assertTrue(domains.contains(TechnologyDomain.AGENTIC_AI));
        assertTrue(domains.contains(TechnologyDomain.AI_ML));
    }

    @Test
    void ragPipelineWithPgvectorClassifiesAsAgentic() {
        Set<TechnologyDomain> domains = taxonomy.classifyDomains("Built RAG pipeline with pgvector");
        assertTrue(domains.contains(TechnologyDomain.AGENTIC_AI));
    }

    @Test
    void javaAwsKubernetesLlmRagClassifiesAppropriateDomains() {
        Set<TechnologyDomain> domains = taxonomy.classifyDomains("Java + AWS + Kubernetes + LLM + RAG");
        assertTrue(domains.contains(TechnologyDomain.AI_ML), "LLM should signal AI_ML");
        assertTrue(domains.contains(TechnologyDomain.AGENTIC_AI), "RAG should signal AGENTIC_AI");
    }

    @Test
    void matchedTechnologiesReturnsCanonicalNamesNotAliases() {
        List<String> matched = taxonomy.matchedTechnologies("We use LangGraph and MCP for our agent platform");
        assertTrue(matched.contains("LangGraph"));
        assertTrue(matched.contains("MCP"));
    }

    // ── Negative cases — false-positive guards ──────────────────────────────────────

    @Test
    void emailSupportSpecialistRetailDomainDoesNotClassifyAsAiMl() {
        Set<TechnologyDomain> domains = taxonomy.classifyDomains("Email support specialist, retail domain");
        assertFalse(domains.contains(TechnologyDomain.AI_ML), "\"ai\" must not fire inside \"email\"/\"retail\"/\"domain\"");
    }

    @Test
    void storageEngineerAverageUptimeDoesNotClassifyRagAsAgentic() {
        Set<TechnologyDomain> domains = taxonomy.classifyDomains("Storage engineer, average uptime");
        assertFalse(domains.contains(TechnologyDomain.AGENTIC_AI), "\"rag\" must not fire inside \"storage\"/\"average\"");
    }

    @Test
    void htmlCssDeveloperDoesNotClassifyMlAsAiMl() {
        Set<TechnologyDomain> domains = taxonomy.classifyDomains("HTML/CSS developer");
        assertFalse(domains.contains(TechnologyDomain.AI_ML), "\"ml\" must not fire inside \"html\"");
    }

    @Test
    void rapidApplicationDeveloperCapitalMarketsDoesNotClassifyAsAiMl() {
        // Guards the "api" substring risk ("rapid", "capital") even though bare "api" is not in the
        // vocabulary at all — this pins that no other entry accidentally fires on this text either.
        Set<TechnologyDomain> domains = taxonomy.classifyDomains("Rapid application developer, capital markets");
        assertFalse(domains.contains(TechnologyDomain.AI_ML));
        assertFalse(domains.contains(TechnologyDomain.AGENTIC_AI));
    }

    @Test
    void bedrockOfEngineeringCultureDoesNotClassifyAsAiMl() {
        Set<TechnologyDomain> domains = taxonomy.classifyDomains("The bedrock of our engineering culture");
        assertFalse(domains.contains(TechnologyDomain.AI_ML), "bare \"bedrock\" must not match — only the phrase \"aws bedrock\" does");
    }

    // ── Deliberate exclusions (documented in TechnologyTaxonomy's class javadoc) ────

    @Test
    void bareCvDoesNotClassifyAsAiMlOnlyThePhraseComputerVisionDoes() {
        assertFalse(taxonomy.classifyDomains("Please submit your CV and cover letter").contains(TechnologyDomain.AI_ML),
                "\"CV\" overwhelmingly means curriculum vitae in job postings, never treated as a signal");
        assertTrue(taxonomy.classifyDomains("Experience with computer vision models").contains(TechnologyDomain.AI_ML));
    }

    @Test
    void bareApiNeverClassifiesAsAiMlRegardlessOfBoundary() {
        assertFalse(taxonomy.classifyDomains("REST API design and API-first architecture").contains(TechnologyDomain.AI_ML),
                "\"API\" is a generic software term, not an AI signal — never in the vocabulary");
    }

    @Test
    void bareSdkNeverClassifiesAsAgenticOnlyTheFullPhraseDoes() {
        assertFalse(taxonomy.classifyDomains("Android SDK and iOS SDK development").contains(TechnologyDomain.AGENTIC_AI),
                "\"SDK\" is a generic software term — only \"OpenAI Agents SDK\" is in the vocabulary");
        assertTrue(taxonomy.classifyDomains("Built with the OpenAI Agents SDK").contains(TechnologyDomain.AGENTIC_AI));
    }

    @Test
    void blankAndNullTextClassifyAsEmpty() {
        assertEquals(Set.of(), taxonomy.classifyDomains(null));
        assertEquals(Set.of(), taxonomy.classifyDomains(""));
        assertEquals(Set.of(), taxonomy.classifyDomains("   "));
    }
}
