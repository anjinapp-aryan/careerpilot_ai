package ai.careerpilot.jobdiscovery;

import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;

import java.util.Set;

/**
 * Phase 4 — the deterministic classification result {@link JobIntelligenceClassifier} produces
 * for one job, ready to persist. Not a scoring output — see {@link JobIntelligenceClassifier}'s
 * own javadoc for the explicit persist-not-rank boundary.
 */
public record JobIntelligence(
        Set<TechnologyDomain> techDomains,
        JobRelevanceLevel aiRelevance,
        JobRelevanceLevel agenticAiRelevance) {

    public static JobIntelligence empty() {
        return new JobIntelligence(Set.of(), JobRelevanceLevel.NONE, JobRelevanceLevel.NONE);
    }
}
