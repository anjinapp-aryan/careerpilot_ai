package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.Job;
import ai.careerpilot.jobdiscovery.JobIntelligenceBackfillService.BackfillReport;
import ai.careerpilot.repo.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Phase 4 — Career Intelligence roadmap. Behavioral guards for the capped, idempotent,
 * non-destructive backfill: resumable via the repository's own "missing" query, rate-limited via
 * the per-run cap (no external call to throttle), safe to re-run, deterministic, and never
 * touching an existing job's unrelated fields.
 */
class JobIntelligenceBackfillServiceTest {

    private JobRepository jobs;
    private JobIntelligenceBackfillService service;

    @BeforeEach
    void setUp() {
        jobs = mock(JobRepository.class);
        JobTaxonomy taxonomy = new JobTaxonomy();
        JobScoring scoring = new JobScoring(taxonomy);
        StructuredSkillExtractor extractor = new StructuredSkillExtractor(scoring, new TechnologyTaxonomy());
        service = new JobIntelligenceBackfillService(jobs, extractor, new JobIntelligenceClassifier(), 200);
        when(jobs.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private Job job(String title, String description) {
        return Job.builder().id(UUID.randomUUID()).title(title).company("Acme")
                .description(description).skills("existing,legacy,values").build();
    }

    @Test
    void processesJobsMissingIntelligenceAndPersistsAllFourFields() {
        Job agentic = job("Senior Agentic AI Engineer", "Built a multi-agent LangGraph platform using MCP.");
        when(jobs.findDiscoveredMissingIntelligence(200)).thenReturn(List.of(agentic));

        BackfillReport report = service.backfillMissingIntelligence();

        assertEquals(1, report.candidates());
        assertEquals(1, report.processed());
        assertEquals(0, report.failed());
        assertNotNull(agentic.getStructuredSkillsJson());
        assertNotNull(agentic.getTechDomainsJson());
        assertNotNull(agentic.getAiRelevance());
        assertNotNull(agentic.getAgenticAiRelevance());
        assertEquals("CORE", agentic.getAgenticAiRelevance());
        verify(jobs).save(agentic);
    }

    @Test
    void nonTechJobPersistsNoneRelevanceRatherThanLeavingFieldsUnset() {
        Job retail = job("Retail Store Manager", "Customer service and inventory management.");
        when(jobs.findDiscoveredMissingIntelligence(200)).thenReturn(List.of(retail));

        service.backfillMissingIntelligence();

        assertEquals("NONE", retail.getAiRelevance());
        assertEquals("NONE", retail.getAgenticAiRelevance());
        assertNull(retail.getStructuredSkillsJson(), "no vocabulary matches → structuredSkillsJson stays null, not \"[]\"");
    }

    @Test
    void nonDestructiveDoesNotTouchUnrelatedExistingFields() {
        Job existing = job("Senior Java Engineer", "Java, Spring Boot, AWS.");
        existing.setSkills("original,csv,skills");
        when(jobs.findDiscoveredMissingIntelligence(200)).thenReturn(List.of(existing));

        service.backfillMissingIntelligence();

        assertEquals("original,csv,skills", existing.getSkills(), "flat legacy skills field must be untouched");
        assertEquals("Senior Java Engineer", existing.getTitle());
        assertEquals("Acme", existing.getCompany());
    }

    @Test
    void oneJobFailureNeverAbortsTheBatch() {
        Job good = job("Senior AI Platform Engineer", "LLM and RAG production systems.");
        Job broken = job(null, null); // triggers no exception in practice, but the batch-isolation contract is what matters
        when(jobs.findDiscoveredMissingIntelligence(200)).thenReturn(List.of(good, broken));
        // Force a failure on the second job specifically to prove isolation.
        doThrow(new RuntimeException("db down")).doAnswer(inv -> inv.getArgument(0))
                .when(jobs).save(any());

        BackfillReport report = service.backfillMissingIntelligence();

        assertEquals(2, report.candidates());
        assertEquals(1, report.failed());
        assertEquals(1, report.processed());
    }

    @Test
    void ratesLimitedByPerRunCapNotBySleeping() {
        // The repository query itself enforces the cap — verify the exact limit is passed through.
        when(jobs.findDiscoveredMissingIntelligence(50)).thenReturn(List.of());
        BackfillReport report = service.backfillMissingIntelligence(50);
        verify(jobs).findDiscoveredMissingIntelligence(50);
        assertEquals(0, report.candidates());
    }

    @Test
    void resumableAcrossRunsViaTheMissingQueryItself() {
        // Run 1 processes job A; a genuinely-classified row (ai_relevance now set) would no longer
        // appear in a real "missing" query — simulate that by returning only B on the second call.
        Job a = job("AI Engineer", "Built LLM services.");
        Job b = job("Backend Engineer", "Java and Spring Boot.");
        when(jobs.findDiscoveredMissingIntelligence(200)).thenReturn(List.of(a)).thenReturn(List.of(b));

        BackfillReport first = service.backfillMissingIntelligence();
        BackfillReport second = service.backfillMissingIntelligence();

        assertEquals(1, first.processed());
        assertEquals(1, second.processed());
        assertNotNull(a.getAiRelevance());
        assertNotNull(b.getAiRelevance());
    }

    @Test
    void reRunningOnAlreadyProcessedJobsIsSafeAndDeterministic() {
        Job job = job("AI Platform Engineer", "LLM, RAG, and vector database work.");
        when(jobs.findDiscoveredMissingIntelligence(200)).thenReturn(List.of(job));

        service.backfillMissingIntelligence();
        String firstRun = job.getAiRelevance();
        String firstStructured = job.getStructuredSkillsJson();

        service.backfillMissingIntelligence(); // safe to call again with the same input
        assertEquals(firstRun, job.getAiRelevance(), "same input must always produce the same classification");
        assertEquals(firstStructured, job.getStructuredSkillsJson());
    }

    @Test
    void emptyMissingQueryProducesEmptyReportAndNoSaves() {
        when(jobs.findDiscoveredMissingIntelligence(200)).thenReturn(List.of());
        BackfillReport report = service.backfillMissingIntelligence();
        assertEquals(0, report.candidates());
        assertEquals(0, report.processed());
        verify(jobs, never()).save(any());
    }
}
