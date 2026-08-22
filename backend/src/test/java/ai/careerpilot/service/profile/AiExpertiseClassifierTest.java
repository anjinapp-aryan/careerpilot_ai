package ai.careerpilot.service.profile;

import ai.careerpilot.jobdiscovery.TechnologyTaxonomy.TechnologyDomain;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pure unit tests for the deterministic verbSignal → level rollup, isolated from persistence and
 * the LLM extraction path (both covered separately in {@link CandidateProfileServiceTest} and
 * {@link CandidateProfileExtractorTest}).
 */
class AiExpertiseClassifierTest {

    private final AiExpertiseClassifier classifier = new AiExpertiseClassifier();

    private AiEvidenceEntry e(TechnologyDomain domain, AiEvidenceEntry.VerbSignal verb) {
        return new AiEvidenceEntry("Tech", domain, "grounded quote", verb);
    }

    @Test
    void emptyEvidenceRollsUpToNoneForBothDomains() {
        AiExpertiseClassifier.Classification c = classifier.classify(List.of());
        assertEquals(AiExpertiseLevel.NONE, c.aiExpertiseLevel());
        assertEquals(AiExpertiseLevel.NONE, c.agenticAiExpertiseLevel());
    }

    @Test
    void nullEvidenceListRollsUpToNoneSafely() {
        AiExpertiseClassifier.Classification c = classifier.classify(null);
        assertEquals(AiExpertiseLevel.NONE, c.aiExpertiseLevel());
        assertEquals(AiExpertiseLevel.NONE, c.agenticAiExpertiseLevel());
    }

    @Test
    void mentionedMapsToFamiliar() {
        var c = classifier.classify(List.of(e(TechnologyDomain.AI_ML, AiEvidenceEntry.VerbSignal.MENTIONED)));
        assertEquals(AiExpertiseLevel.FAMILIAR, c.aiExpertiseLevel());
    }

    @Test
    void usedMapsToPractitioner() {
        var c = classifier.classify(List.of(e(TechnologyDomain.AI_ML, AiEvidenceEntry.VerbSignal.USED)));
        assertEquals(AiExpertiseLevel.PRACTITIONER, c.aiExpertiseLevel());
    }

    @Test
    void builtMapsToPractitioner() {
        var c = classifier.classify(List.of(e(TechnologyDomain.AGENTIC_AI, AiEvidenceEntry.VerbSignal.BUILT)));
        assertEquals(AiExpertiseLevel.PRACTITIONER, c.agenticAiExpertiseLevel());
    }

    @Test
    void architectedMapsToExpert() {
        var c = classifier.classify(List.of(e(TechnologyDomain.AGENTIC_AI, AiEvidenceEntry.VerbSignal.ARCHITECTED)));
        assertEquals(AiExpertiseLevel.EXPERT, c.agenticAiExpertiseLevel());
    }

    @Test
    void aiMlAndAgenticAiAreClassifiedIndependently() {
        var c = classifier.classify(List.of(
                e(TechnologyDomain.AI_ML, AiEvidenceEntry.VerbSignal.MENTIONED),
                e(TechnologyDomain.AGENTIC_AI, AiEvidenceEntry.VerbSignal.ARCHITECTED)));
        assertEquals(AiExpertiseLevel.FAMILIAR, c.aiExpertiseLevel());
        assertEquals(AiExpertiseLevel.EXPERT, c.agenticAiExpertiseLevel());
    }

    @Test
    void multipleEntriesInSameDomainTakeTheMaximum() {
        var c = classifier.classify(List.of(
                e(TechnologyDomain.AI_ML, AiEvidenceEntry.VerbSignal.MENTIONED),
                e(TechnologyDomain.AI_ML, AiEvidenceEntry.VerbSignal.BUILT),
                e(TechnologyDomain.AI_ML, AiEvidenceEntry.VerbSignal.USED)));
        assertEquals(AiExpertiseLevel.PRACTITIONER, c.aiExpertiseLevel());
    }

    @Test
    void entryWithNullVerbSignalContributesNothing() {
        AiEvidenceEntry malformed = new AiEvidenceEntry("Tech", TechnologyDomain.AI_ML, "quote", null);
        var c = classifier.classify(List.of(malformed));
        assertEquals(AiExpertiseLevel.NONE, c.aiExpertiseLevel());
    }

    @Test
    void entryWithBlankEvidenceQuoteIsNeverTrusted() {
        AiEvidenceEntry ungrounded = new AiEvidenceEntry("Tech", TechnologyDomain.AI_ML, "  ", AiEvidenceEntry.VerbSignal.ARCHITECTED);
        var c = classifier.classify(List.of(ungrounded));
        assertEquals(AiExpertiseLevel.NONE, c.aiExpertiseLevel(), "ungrounded evidence must never reach EXPERT");
    }

    @Test
    void listContainingNullEntryIsHandledSafely() {
        List<AiEvidenceEntry> withNull = new java.util.ArrayList<>();
        withNull.add(e(TechnologyDomain.AI_ML, AiEvidenceEntry.VerbSignal.USED));
        withNull.add(null);
        var c = classifier.classify(withNull);
        assertEquals(AiExpertiseLevel.PRACTITIONER, c.aiExpertiseLevel());
    }

    @Test
    void ordinalOrderMatchesIntendedStrengthRanking() {
        assertTrue(AiExpertiseLevel.NONE.ordinal() < AiExpertiseLevel.FAMILIAR.ordinal());
        assertTrue(AiExpertiseLevel.FAMILIAR.ordinal() < AiExpertiseLevel.PRACTITIONER.ordinal());
        assertTrue(AiExpertiseLevel.PRACTITIONER.ordinal() < AiExpertiseLevel.EXPERT.ordinal());
    }
}
