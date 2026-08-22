package ai.careerpilot.service.profile;

import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;

/**
 * One piece of LLM-extracted, resume-grounded evidence for a specific AI/ML or Agentic-AI
 * technology — Phase 2 of the Career Intelligence roadmap. The LLM's role is strictly limited to
 * this: naming a technology, its {@link TechnologyDomain} (reusing Phase 1's exact enum, not a
 * duplicate), a quote/paraphrase grounding the claim, and the strongest verb-tense context found.
 * It never reports an expertise level itself — {@link AiExpertiseClassifier} derives that
 * deterministically from {@code verbSignal} alone.
 */
public record AiEvidenceEntry(
        String technology,
        TechnologyDomain domain,
        String evidenceQuote,
        VerbSignal verbSignal) {

    /** Contextual strength, weakest to strongest — ordinal order matters for the classifier's MAX rollup. */
    public enum VerbSignal { MENTIONED, USED, BUILT, ARCHITECTED }
}
