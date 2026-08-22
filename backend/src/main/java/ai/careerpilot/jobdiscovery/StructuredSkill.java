package ai.careerpilot.jobdiscovery;

import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;

/**
 * Phase 3 — one entry in a {@code Job}'s structured skill list. Two possible provenances,
 * recorded in {@code source} rather than merged away: a {@link TechnologyTaxonomy} match carries
 * real {@code category}/{@code domain} metadata; a legacy {@code JobScoring.SKILL_VOCABULARY}
 * match carries neither (Phase 1 never built a general category system, and this phase does not
 * invent one — {@code category}/{@code domain} are {@code null} rather than guessed).
 *
 * <p>{@code TECHNOLOGY_TAXONOMY} is canonical: {@link StructuredSkillExtractor} never emits a
 * {@code SKILL_VOCABULARY} entry whose raw term is itself one of {@link
 * TechnologyTaxonomy}'s own aliases — see {@link TechnologyTaxonomy#isKnownAlias(String)}.
 */
public record StructuredSkill(String canonicalName, String category, TechnologyDomain domain, Source source) {

    public enum Source { TECHNOLOGY_TAXONOMY, SKILL_VOCABULARY }
}
