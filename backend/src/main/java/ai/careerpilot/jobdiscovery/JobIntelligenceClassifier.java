package ai.careerpilot.jobdiscovery;

import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Phase 4 — Career Intelligence roadmap. Pure, deterministic derivation of {@link JobIntelligence}
 * from {@link StructuredSkillExtractor}'s already-computed {@link StructuredSkill} list — the
 * exact same output Phase 3 produces, never a second classification pass and never a new
 * vocabulary. No LLM call, no I/O, no randomness.
 *
 * <p><b>Persist, don't rank.</b> This class produces intelligence for storage only. It is never
 * called by {@code JobMatchingService}/{@code JobScoring}, never influences {@code scoreV2} or any
 * ranking weight, and introduces no booster — that is exclusively Phase 5's scope. Callers
 * ({@link JobNormalizer}, {@code JobIntelligenceBackfillService}) only ever write this class's
 * output to the {@code jobs} table.
 *
 * <p><b>Relevance rule</b> (per domain, independently for AI_ML and AGENTIC_AI): zero matches in
 * the full text → {@code NONE}; a domain match appearing in the <i>title</i>, or three or more
 * matches anywhere → {@code CORE} (title placement and match density are both strong, honest
 * signals — neither is fabricated); exactly two matches → {@code RELEVANT}; exactly one →
 * {@code MENTIONED}.
 */
@Component
public class JobIntelligenceClassifier {

    public JobIntelligence classify(List<StructuredSkill> fullTextMatches, List<StructuredSkill> titleMatches) {
        List<StructuredSkill> full = fullTextMatches == null ? List.of() : fullTextMatches;
        List<StructuredSkill> title = titleMatches == null ? List.of() : titleMatches;

        Set<TechnologyDomain> domains = EnumSet.noneOf(TechnologyDomain.class);
        for (StructuredSkill s : full) {
            if (s != null && s.domain() != null) domains.add(s.domain());
        }

        return new JobIntelligence(domains,
                relevance(full, title, TechnologyDomain.AI_ML),
                relevance(full, title, TechnologyDomain.AGENTIC_AI));
    }

    private static JobRelevanceLevel relevance(List<StructuredSkill> full, List<StructuredSkill> title, TechnologyDomain domain) {
        long count = full.stream().filter(s -> s != null && s.domain() == domain).count();
        if (count == 0) return JobRelevanceLevel.NONE;

        boolean inTitle = title.stream().anyMatch(s -> s != null && s.domain() == domain);
        if (inTitle || count >= 3) return JobRelevanceLevel.CORE;
        if (count == 2) return JobRelevanceLevel.RELEVANT;
        return JobRelevanceLevel.MENTIONED;
    }
}
