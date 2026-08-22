package ai.careerpilot.service.profile;

import ai.careerpilot.ai.AiGatewayService;
import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Parse/validate guards for the AI extraction — the failure modes that matter when an LLM
 * returns fenced, prose-prefixed, or malformed output. Exercises {@code parseAndValidate}
 * directly (no AI call needed). {@code aiEvidence} parsing (Phase 2) is exercised here
 * independent of the {@code candidate.ai-expertise.enabled} flag, since the flag only decides
 * whether the prompt *asks* for the key — parsing it when present is unconditional and must be
 * safe either way.
 */
class CandidateProfileExtractorTest {

    private final CandidateProfileExtractor extractor =
            new CandidateProfileExtractor(mock(AiGatewayService.class), 12000, false);

    private static final String VALID = """
            {
              "yearsExperience": 12,
              "currentRole": "Senior Java Developer",
              "seniority": "Architect",
              "skills": ["Java", "Spring Boot", "AWS"],
              "targetRoles": ["Solution Architect", "Tech Lead"],
              "domains": ["Finance"],
              "languages": ["English"],
              "profileSummary": "Experienced backend engineer.",
              "confidenceScore": 0.86
            }
            """;

    @Test
    void parsesCleanJson() {
        ResumeIntelligence ri = extractor.parseAndValidate(VALID);
        assertEquals(12, ri.yearsExperience());
        assertEquals("Senior Java Developer", ri.currentRole());
        assertEquals("Architect", ri.seniority());
        assertEquals(3, ri.skills().size());
        assertTrue(ri.targetRoles().contains("Tech Lead"));
        assertEquals(0, BigDecimal.valueOf(0.86).compareTo(ri.confidenceScore()));
    }

    @Test
    void stripsMarkdownFences() {
        String fenced = "```json\n" + VALID + "\n```";
        assertEquals("Architect", extractor.parseAndValidate(fenced).seniority());
    }

    @Test
    void salvagesJsonWithPreambleProse() {
        String noisy = "Sure! Here is the extraction:\n" + VALID + "\nHope this helps.";
        assertEquals("Senior Java Developer", extractor.parseAndValidate(noisy).currentRole());
    }

    @Test
    void clampsConfidenceToUnitInterval() {
        String over = VALID.replace("0.86", "9.9");
        assertEquals(0, BigDecimal.ONE.compareTo(extractor.parseAndValidate(over).confidenceScore()));
    }

    @Test
    void coercesStringYearsToInt() {
        String s = VALID.replace("\"yearsExperience\": 12", "\"yearsExperience\": \"12 years\"");
        assertEquals(12, extractor.parseAndValidate(s).yearsExperience());
    }

    @Test
    void throwsOnNonJson() {
        assertThrows(ProfileExtractionException.class,
                () -> extractor.parseAndValidate("the model refused"));
    }

    @Test
    void throwsWhenNeitherRoleNorSkills() {
        String empty = """
                {"currentRole": null, "skills": [], "confidenceScore": 0.2}
                """;
        assertThrows(ProfileExtractionException.class, () -> extractor.parseAndValidate(empty));
    }

    @Test
    void extractRejectsEmptyResume() {
        assertThrows(ProfileExtractionException.class, () -> extractor.extract("   "));
    }

    @Test
    void parsesExtendedFieldsWhenPresent() {
        String extended = VALID.replace(
                "\"confidenceScore\": 0.86",
                """
                "confidenceScore": 0.86,
                  "technologies": ["Kafka", "Docker"],
                  "certifications": ["PMP"],
                  "industries": ["Financial Services"],
                  "leadershipExperience": true,
                  "cloudExpertise": false,
                  "careerGoals": ["Engineering Manager"]""");
        ResumeIntelligence ri = extractor.parseAndValidate(extended);
        assertEquals(List.of("Kafka", "Docker"), ri.technologies());
        assertEquals(List.of("PMP"), ri.certifications());
        assertEquals(List.of("Financial Services"), ri.industries());
        assertEquals(Boolean.TRUE, ri.leadershipExperience());
        assertEquals(Boolean.FALSE, ri.cloudExpertise());
        assertEquals(List.of("Engineering Manager"), ri.careerGoals());
    }

    @Test
    void extendedFieldsDefaultToEmptyWhenAbsent() {
        ResumeIntelligence ri = extractor.parseAndValidate(VALID);
        assertTrue(ri.technologies().isEmpty());
        assertTrue(ri.certifications().isEmpty());
        assertTrue(ri.industries().isEmpty());
        assertNull(ri.leadershipExperience());
        assertNull(ri.cloudExpertise());
        assertTrue(ri.careerGoals().isEmpty());
    }

    // ── Phase 2 — aiEvidence parsing ─────────────────────────────────────────────────

    @Test
    void aiEvidenceDefaultsToEmptyWhenAbsent() {
        assertTrue(extractor.parseAndValidate(VALID).aiEvidence().isEmpty());
    }

    @Test
    void parsesValidAiEvidenceEntries() {
        String withEvidence = VALID.replace(
                "\"confidenceScore\": 0.86",
                """
                "confidenceScore": 0.86,
                  "aiEvidence": [
                    {"technology": "LangGraph", "domain": "AGENTIC_AI",
                     "evidenceQuote": "Architected a production multi-agent LangGraph platform",
                     "verbSignal": "ARCHITECTED"},
                    {"technology": "LLM", "domain": "AI_ML",
                     "evidenceQuote": "Used OpenAI API for text generation", "verbSignal": "USED"}
                  ]""");
        List<AiEvidenceEntry> evidence = extractor.parseAndValidate(withEvidence).aiEvidence();
        assertEquals(2, evidence.size());
        assertEquals("LangGraph", evidence.get(0).technology());
        assertEquals(TechnologyDomain.AGENTIC_AI, evidence.get(0).domain());
        assertEquals(AiEvidenceEntry.VerbSignal.ARCHITECTED, evidence.get(0).verbSignal());
        assertEquals(AiEvidenceEntry.VerbSignal.USED, evidence.get(1).verbSignal());
    }

    @Test
    void dropsAiEvidenceEntriesMissingAnyRequiredField() {
        String withBadEvidence = VALID.replace(
                "\"confidenceScore\": 0.86",
                """
                "confidenceScore": 0.86,
                  "aiEvidence": [
                    {"technology": "LangGraph", "domain": "AGENTIC_AI", "verbSignal": "ARCHITECTED"},
                    {"domain": "AI_ML", "evidenceQuote": "no technology name", "verbSignal": "USED"},
                    {"technology": "MCP", "domain": "AGENTIC_AI", "evidenceQuote": "  ", "verbSignal": "USED"}
                  ]""");
        // All three entries are missing a required field (no quote / no technology / blank quote)
        // — every one must be dropped, never guessed.
        assertTrue(extractor.parseAndValidate(withBadEvidence).aiEvidence().isEmpty());
    }

    @Test
    void dropsAiEvidenceEntryWithUnrecognizedDomainOrVerbSignal() {
        String withUnknownEnum = VALID.replace(
                "\"confidenceScore\": 0.86",
                """
                "confidenceScore": 0.86,
                  "aiEvidence": [
                    {"technology": "Excel", "domain": "OFFICE_TOOLS",
                     "evidenceQuote": "Used Excel for reporting", "verbSignal": "USED"},
                    {"technology": "RAG", "domain": "AGENTIC_AI",
                     "evidenceQuote": "Built a RAG pipeline", "verbSignal": "MASTERED"}
                  ]""");
        assertTrue(extractor.parseAndValidate(withUnknownEnum).aiEvidence().isEmpty());
    }
}
