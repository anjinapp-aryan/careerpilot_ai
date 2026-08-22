package ai.careerpilot.jobdiscovery;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SourceQualityClassifierTest {

    private final SourceQualityClassifier classifier = new SourceQualityClassifier();

    @Test
    void directEmployerAtsProvidersClassifyAsDirectAts() {
        for (String source : new String[]{"greenhouse", "lever", "ashby", "smartrecruiters", "workday"}) {
            assertEquals(SourceQuality.DIRECT_ATS, classifier.classify(source), source);
        }
    }

    @Test
    void knownTrustedAggregatorsClassifyCorrectly() {
        assertEquals(SourceQuality.TRUSTED_AGGREGATOR, classifier.classify("adzuna"));
        assertEquals(SourceQuality.TRUSTED_AGGREGATOR, classifier.classify("jooble"));
    }

    @Test
    void remoteBoardsClassifyCorrectly() {
        assertEquals(SourceQuality.REMOTE_BOARD, classifier.classify("remoteok"));
        assertEquals(SourceQuality.REMOTE_BOARD, classifier.classify("arbeitnow"));
        assertEquals(SourceQuality.REMOTE_BOARD, classifier.classify("ai-dev-jobs"));
    }

    @Test
    void unknownSourceFallsBackSafely() {
        assertEquals(SourceQuality.UNKNOWN, classifier.classify("some-future-provider"));
        assertEquals(SourceQuality.UNKNOWN, classifier.classify("linkedin")); // permanent dark stub
    }

    @Test
    void missingSourceMetadataNeverThrows() {
        assertEquals(SourceQuality.UNKNOWN, classifier.classify(null));
        assertEquals(SourceQuality.UNKNOWN, classifier.classify(""));
        assertEquals(SourceQuality.UNKNOWN, classifier.classify("   "));
    }

    @Test
    void classificationIsCaseAndWhitespaceNormalized() {
        assertEquals(SourceQuality.DIRECT_ATS, classifier.classify("Greenhouse"));
        assertEquals(SourceQuality.DIRECT_ATS, classifier.classify("  greenhouse  "));
        assertEquals(SourceQuality.DIRECT_ATS, classifier.classify("GREENHOUSE"));
    }
}
