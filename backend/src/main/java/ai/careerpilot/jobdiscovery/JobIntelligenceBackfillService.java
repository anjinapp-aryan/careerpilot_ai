package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.Job;
import ai.careerpilot.repo.JobRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Phase 4 — Career Intelligence roadmap. Populates {@code structuredSkills}/{@code techDomains}/
 * {@code aiRelevance}/{@code agenticAiRelevance} for existing discovered jobs that predate the
 * Phase 3/4 columns, or predate this service ever running on them. Mirrors {@link
 * JobEmbeddingService}'s exact capped-pass shape:
 *
 * <ul>
 *   <li><b>Idempotent + capped</b>: {@link #backfillMissingIntelligence()} only touches rows with
 *       no persisted intelligence yet (see {@link JobRepository#findDiscoveredMissingIntelligence}),
 *       up to a configurable per-run cap — re-running is always safe, cost is always bounded.</li>
 *   <li><b>Resumable</b>: each capped run processes the oldest still-missing batch; a run that
 *       doesn't cover the whole backlog simply leaves the rest for the next run — no extra
 *       cursor/offset state needed, the "missing" query itself is the resume point.</li>
 *   <li><b>Deterministic, no external call</b>: unlike the LLM-backed candidate-profile backfill,
 *       this is pure Java over {@link StructuredSkillExtractor}/{@link JobIntelligenceClassifier}
 *       — no rate limit to respect, so the cap alone is the throttle (matches {@link
 *       JobEmbeddingService}'s own reasoning for not sleeping between rows).</li>
 *   <li><b>Non-destructive</b>: writes only the four new/Phase-3 columns; every other field on the
 *       row (including {@code firstSeenAt}, if already set) is left untouched.</li>
 * </ul>
 */
@Service
public class JobIntelligenceBackfillService {

    private static final Logger log = LoggerFactory.getLogger(JobIntelligenceBackfillService.class);

    private final JobRepository jobs;
    private final StructuredSkillExtractor structuredSkillExtractor;
    private final JobIntelligenceClassifier classifier;
    private final ObjectMapper mapper = new ObjectMapper();
    private final int maxPerRun;

    public JobIntelligenceBackfillService(JobRepository jobs,
                                          StructuredSkillExtractor structuredSkillExtractor,
                                          JobIntelligenceClassifier classifier,
                                          @Value("${jobs.intelligence.backfill.max-per-run:200}") int maxPerRun) {
        this.jobs = jobs;
        this.structuredSkillExtractor = structuredSkillExtractor;
        this.classifier = classifier;
        this.maxPerRun = maxPerRun;
    }

    public record BackfillReport(int candidates, int processed, int failed) {}

    /** Backfill up to the configured per-run cap of jobs missing intelligence. */
    public BackfillReport backfillMissingIntelligence() {
        return backfillMissingIntelligence(maxPerRun);
    }

    @Transactional
    public BackfillReport backfillMissingIntelligence(int limit) {
        List<Job> batch = jobs.findDiscoveredMissingIntelligence(Math.max(0, limit));
        int processed = 0, failed = 0;
        for (Job job : batch) {
            try {
                applyIntelligence(job);
                processed++;
            } catch (Exception e) {   // one job's failure never aborts the batch
                log.warn("JOB_INTELLIGENCE_BACKFILL job={} unexpected error: {}", job.getId(), e.toString());
                failed++;
            }
        }
        if (!batch.isEmpty()) {
            log.info("JOB_INTELLIGENCE_BACKFILL candidates={} processed={} failed={} cap={}",
                    batch.size(), processed, failed, limit);
        }
        return new BackfillReport(batch.size(), processed, failed);
    }

    /**
     * Same derivation {@link JobNormalizer#toJob} uses at ingestion — one extraction pass over
     * the job's title+description, reused for both the structured-skill list and the
     * classification, exactly like the live ingestion path (no duplicated logic).
     */
    private void applyIntelligence(Job job) {
        String title = job.getTitle();
        String text = (title == null ? "" : title) + " " + (job.getDescription() == null ? "" : job.getDescription());

        List<StructuredSkill> structured = structuredSkillExtractor.extract(text);
        List<StructuredSkill> titleStructured = structuredSkillExtractor.extract(title);
        JobIntelligence intelligence = classifier.classify(structured, titleStructured);

        job.setStructuredSkillsJson(toJsonOrNull(structured));
        job.setTechDomainsJson(toJsonOrNull(intelligence.techDomains()));
        job.setAiRelevance(intelligence.aiRelevance().name());
        job.setAgenticAiRelevance(intelligence.agenticAiRelevance().name());
        jobs.save(job);
    }

    private String toJsonOrNull(java.util.Collection<?> value) {
        if (value == null || value.isEmpty()) return null;
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            return null;
        }
    }
}
