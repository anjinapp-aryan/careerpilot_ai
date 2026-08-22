package ai.careerpilot.jobdiscovery;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase 3 — Career Intelligence roadmap. Produces the canonical {@link StructuredSkill} list for
 * a job's free text by combining two already-existing, unmodified extractors — never a third
 * vocabulary, never a relational skill table:
 *
 * <ol>
 *   <li>{@link TechnologyTaxonomy#matchedTechnologyDetails(String)} (Phase 1) — the canonical
 *       source for AI/Agentic-AI technologies, carrying real domain/category metadata.</li>
 *   <li>{@link JobScoring#extractSkills(String)} (existing, boundary-fixed in Phase 1) — the
 *       general skill vocabulary, unmodified and untouched by this phase.</li>
 * </ol>
 *
 * <p><b>Canonicalization rule</b>: a {@code JobScoring} hit is dropped when it is itself one of
 * {@link TechnologyTaxonomy}'s own known aliases (exact-string match via {@link
 * TechnologyTaxonomy#isKnownAlias(String)}) — the canonical taxonomy entry already represents
 * that exact technology, so the legacy, uncategorized duplicate is redundant. This is alias
 * deduplication only: no fuzzy matching, no semantic merging, so two genuinely different
 * technologies that merely look similar are never collapsed into one.
 */
@Component
public class StructuredSkillExtractor {

    private final JobScoring jobScoring;
    private final TechnologyTaxonomy technologyTaxonomy;

    public StructuredSkillExtractor(JobScoring jobScoring, TechnologyTaxonomy technologyTaxonomy) {
        this.jobScoring = jobScoring;
        this.technologyTaxonomy = technologyTaxonomy;
    }

    public List<StructuredSkill> extract(String text) {
        if (text == null || text.isBlank()) return List.of();

        List<StructuredSkill> out = new ArrayList<>();
        for (TechnologyTaxonomy.TechnologyMatch m : technologyTaxonomy.matchedTechnologyDetails(text)) {
            out.add(new StructuredSkill(m.canonicalName(), m.category(), m.domain(), StructuredSkill.Source.TECHNOLOGY_TAXONOMY));
        }
        for (String legacy : jobScoring.extractSkills(text)) {
            if (technologyTaxonomy.isKnownAlias(legacy)) continue; // already represented canonically above
            out.add(new StructuredSkill(legacy, null, null, StructuredSkill.Source.SKILL_VOCABULARY));
        }
        return out;
    }
}
