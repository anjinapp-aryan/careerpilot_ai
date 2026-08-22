package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.Job;
import ai.careerpilot.jobdiscovery.JobScoring.CandidateContext;
import ai.careerpilot.jobdiscovery.JobScoring.PreferenceContext;
import ai.careerpilot.jobdiscovery.JobScoring.ScoreResultV2;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Behavioral guards for the rebuilt recommendation scoring. These are the exact failure modes the
 * Job-engine audit targeted: industry leakage, sparse-JD skill inflation, junior roles ranking high
 * for senior candidates, role false-negatives, and country mis-inference. Pure functions — no
 * Spring context needed.
 */
class JobScoringTest {

    private final JobTaxonomy taxonomy = new JobTaxonomy();
    private final JobScoring scoring = new JobScoring(taxonomy);

    /** A 12-yr Java/Spring/Cloud engineer targeting architect/backend roles. */
    private CandidateContext seniorJavaCandidate() {
        return new CandidateContext(
                List.of("java", "spring boot", "microservices", "aws", "terraform", "react", "spark"),
                "Java Architect", List.of(), 12, 80);
    }

    private Job job(String title, String description) {
        return Job.builder().title(title).company("Acme").description(description).build();
    }

    @Test
    void seniorBackendRoleScoresHighAndPassesGate() {
        Job j = job("Senior Java Engineer",
                "We need strong Java, Spring Boot, microservices and AWS experience. 8+ years.");
        ScoreResultV2 r = scoring.scoreV2(j, seniorJavaCandidate(), PreferenceContext.empty());

        assertTrue(r.matchScore() >= 80, "relevant senior role should score high, was " + r.matchScore());
        assertTrue(r.matchedSkillFamilyCount() >= 3, "should match >=3 skill families");
        assertTrue(r.matchedRoleCount() >= 1, "Java Architect vs Java Engineer should share a role family");
    }

    @Test
    void sparseJdMentioningOneSkillDoesNotReach100() {
        // The old bug: a JD naming a single skill the candidate has scored 100% on skills.
        Job j = job("Operations Coordinator", "Comfortable with AWS billing dashboards.");
        ScoreResultV2 r = scoring.scoreV2(j, seniorJavaCandidate(), PreferenceContext.empty());

        // One matched family over the denominator floor of 3 → ~33, never 100.
        assertEquals(33, r.breakdown().skills(), "single-skill JD must be capped by the denominator floor");
        assertTrue(r.matchedSkillFamilyCount() < 3, "should not clear the 3-skill gate");
    }

    @Test
    void juniorRoleIsDeprioritisedForSeniorCandidate() {
        Job junior = job("Junior Java Developer", "Entry-level role. Java basics.");
        ScoreResultV2 r = scoring.scoreV2(junior, seniorJavaCandidate(), PreferenceContext.empty());
        assertTrue(r.breakdown().experience() <= 30,
                "12-yr candidate on a junior role should score low on experience, was " + r.breakdown().experience());
    }

    @Test
    void industryClassifierSeparatesTechFromNonTech() {
        assertEquals("MARKETING", taxonomy.classifyFamily("Marketing Manager", "Own our campaigns and SEO."));
        assertEquals("SALES", taxonomy.classifyFamily("Account Executive", "Close deals, hit quota."));
        assertEquals("RECRUITER", taxonomy.classifyFamily("Technical Recruiter", "Source engineering talent."));
        // A role noun in the title wins: "Sales Engineer" is a technical pre-sales role.
        assertEquals("TECH", taxonomy.classifyFamily("Sales Engineer", "Demo our API to customers."));
        assertEquals("TECH", taxonomy.classifyFamily("Senior Java Developer", "Spring Boot microservices."));

        assertTrue(taxonomy.isExcludedFamily("MARKETING"));
        assertFalse(taxonomy.isExcludedFamily("TECH"));
        assertFalse(taxonomy.isExcludedFamily(null));
    }

    @Test
    void roleTaxonomyRelatesArchitectAndBackendFamilies() {
        assertTrue(taxonomy.roleFamilies("Java Architect").contains("ARCHITECT"));
        assertTrue(taxonomy.roleFamilies("Java Architect").contains("BACKEND"));
        assertTrue(taxonomy.roleFamilies("Backend Engineer").contains("BACKEND"));
    }

    @Test
    void skillFamiliesCollapseSpellingVariants() {
        assertEquals(taxonomy.skillFamily("springboot"), taxonomy.skillFamily("spring boot"));
        assertEquals(taxonomy.skillFamily("k8s"), taxonomy.skillFamily("kubernetes"));
        assertEquals(taxonomy.skillFamily("micro services"), taxonomy.skillFamily("microservices"));
    }

    @Test
    void countryInferenceResolvesCommonCitiesAndCountries() {
        JobNormalizer normalizer = new JobNormalizer(scoring, new JobEnricher(taxonomy, new VisaSignalClassifier(), false), true,
                new StructuredSkillExtractor(scoring, new TechnologyTaxonomy()), new JobIntelligenceClassifier(),
                new SourceQualityClassifier());
        assertEquals("Germany", normalizer.inferCountry("Frankfurt"));
        assertEquals("Canada", normalizer.inferCountry("Toronto, Canada"));
        assertEquals("India", normalizer.inferCountry("Bengaluru"));
        assertEquals("United Kingdom", normalizer.inferCountry("Leeds, England"));
        // Unknown location stays null → handled as "international/global", never mislabeled.
        assertNull(normalizer.inferCountry("Worldwide"));
    }

    // ── Phase 3 — structuredSkillsJson wiring through JobNormalizer ─────────────────

    @Test
    void toJobPopulatesStructuredSkillsJsonWhenTechnologiesArePresent() {
        JobNormalizer normalizer = new JobNormalizer(scoring, new JobEnricher(taxonomy, new VisaSignalClassifier(), false), true,
                new StructuredSkillExtractor(scoring, new TechnologyTaxonomy()), new JobIntelligenceClassifier(),
                new SourceQualityClassifier());
        ai.careerpilot.jobdiscovery.provider.RawJob raw = new ai.careerpilot.jobdiscovery.provider.RawJob(
                "ext-1", "Senior Agentic AI Engineer", "Acme", "Remote", null, null, true,
                null, null, null, "Built a multi-agent LangGraph platform using MCP.", List.of(), null, null);

        ai.careerpilot.domain.Job job = normalizer.toJob(raw, "test-source");

        assertNotNull(job.getStructuredSkillsJson(), "structuredSkillsJson must be populated when technologies match");
        assertTrue(job.getStructuredSkillsJson().contains("LangGraph"));
        assertTrue(job.getStructuredSkillsJson().contains("AGENTIC_AI"));
        // The existing flat CSV skills field is unaffected by Phase 3 — still populated as before.
        assertNotNull(job.getSkills());
    }

    @Test
    void toJobLeavesStructuredSkillsJsonNullWhenNothingMatches() {
        JobNormalizer normalizer = new JobNormalizer(scoring, new JobEnricher(taxonomy, new VisaSignalClassifier(), false), true,
                new StructuredSkillExtractor(scoring, new TechnologyTaxonomy()), new JobIntelligenceClassifier(),
                new SourceQualityClassifier());
        ai.careerpilot.jobdiscovery.provider.RawJob raw = new ai.careerpilot.jobdiscovery.provider.RawJob(
                "ext-2", "Retail Store Manager", "Acme", "Remote", null, null, true,
                null, null, null, "Customer service and inventory management.", List.of(), null, null);

        ai.careerpilot.domain.Job job = normalizer.toJob(raw, "test-source");

        assertNull(job.getStructuredSkillsJson(), "null (not \"[]\") when nothing matches");
    }

    @Test
    void toJobPersistsSourceQualityFromTheProviderName() {
        JobNormalizer normalizer = new JobNormalizer(scoring, new JobEnricher(taxonomy, new VisaSignalClassifier(), false), true,
                new StructuredSkillExtractor(scoring, new TechnologyTaxonomy()), new JobIntelligenceClassifier(),
                new SourceQualityClassifier());
        ai.careerpilot.jobdiscovery.provider.RawJob raw = new ai.careerpilot.jobdiscovery.provider.RawJob(
                "ext-3", "Senior Java Engineer", "Acme", "Remote", null, null, true,
                null, null, null, "Java Spring Boot.", List.of(), null, null);

        ai.careerpilot.domain.Job job = normalizer.toJob(raw, "greenhouse");
        assertEquals("DIRECT_ATS", job.getSourceQuality());
    }

    @Test
    void scoreV2AlwaysReturnsZeroLearningBoostAndWithLearningBoostPreservesOtherFields() {
        Job j = job("Senior Java Engineer", "Java, Spring Boot, AWS.");
        ScoreResultV2 r = scoring.scoreV2(j, seniorJavaCandidate(), PreferenceContext.empty());
        assertEquals(0, r.breakdown().learningBoost());

        JobScoring.ScoreBreakdown boosted = r.breakdown().withLearningBoost(12);
        assertEquals(12, boosted.learningBoost());
        assertEquals(r.breakdown().skills(), boosted.skills());
        assertEquals(r.breakdown().role(), boosted.role());
        assertEquals(r.breakdown().experience(), boosted.experience());
    }

    // ── Phase 1 — extractSkills boundary-matching fix ───────────────────────────────

    @Test
    void extractSkillsNoLongerFalsePositivesGoInsideGoogle() {
        // Pre-fix bug: raw substring matching let "go" fire inside "Google Cloud Platform".
        List<String> matched = scoring.extractSkills("Google Cloud Platform engineer, GCP and Azure experience");
        assertFalse(matched.contains("go"), "\"go\" must not match inside \"Google\"");
        assertTrue(matched.contains("gcp"));
        assertTrue(matched.contains("azure"));
    }

    @Test
    void extractSkillsNoLongerFalsePositivesCiInsideOrdinaryWords() {
        // Pre-fix bug: raw substring matching let "ci" fire inside "efficient"/"specific"/"social".
        List<String> matched = scoring.extractSkills("Efficient, specific, social media coordination role");
        assertFalse(matched.contains("ci"), "\"ci\" must not match inside \"efficient\"/\"specific\"/\"social\"");
    }

    @Test
    void extractSkillsStillMatchesLegitimateShortTokensAtWordBoundaries() {
        List<String> matched = scoring.extractSkills("Go (Golang) backend engineer, CI/CD pipeline ownership");
        assertTrue(matched.contains("go"), "standalone \"Go\" must still match");
        assertTrue(matched.contains("golang"));
        assertTrue(matched.contains("ci"), "\"CI\" inside \"CI/CD\" must still match — '/' is a real boundary");
        assertTrue(matched.contains("cd"));
    }

    @Test
    void extractSkillsMatchesNewAiAgenticPhraseVocabulary() {
        List<String> matched = scoring.extractSkills(
                "Built a Generative AI platform using LangGraph, Model Context Protocol tool calling, "
                        + "and a pgvector-backed vector database for RAG.");
        assertTrue(matched.contains("generative ai"));
        assertTrue(matched.contains("langgraph"));
        assertTrue(matched.contains("model context protocol"));
        assertTrue(matched.contains("tool calling"));
        assertTrue(matched.contains("pgvector"));
        assertTrue(matched.contains("vector database"));
        // Bare short acronyms are deliberately absent from SKILL_VOCABULARY (Phase 1 scope).
        assertFalse(JobScoring.SKILL_VOCABULARY.contains("ai"));
        assertFalse(JobScoring.SKILL_VOCABULARY.contains("rag"));
        assertFalse(JobScoring.SKILL_VOCABULARY.contains("mcp"));
        assertFalse(JobScoring.SKILL_VOCABULARY.contains("llm"));
    }

    @Test
    void extractSkillsPreservesAllExistingLegitimateMatchesOnARichJobDescription() {
        List<String> matched = scoring.extractSkills(
                "Senior Java engineer: Spring Boot, Kubernetes, Docker, AWS, Kafka, PostgreSQL, "
                        + "GraphQL, microservices, Jenkins, Git, Agile/Scrum, system design, leadership.");
        for (String expected : List.of("java", "spring boot", "kubernetes", "docker", "aws", "kafka",
                "postgresql", "graphql", "microservices", "jenkins", "git", "agile", "scrum",
                "system design", "leadership")) {
            assertTrue(matched.contains(expected), "expected legitimate match for: " + expected);
        }
    }
}
