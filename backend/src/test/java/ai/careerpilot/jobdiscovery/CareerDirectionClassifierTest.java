package ai.careerpilot.jobdiscovery;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Phase 5 — pure classification tests only. {@link CareerDirectionClassifier} is not wired into
 * {@code JobMatchingService} or any API; these tests exist solely to prove the logic Phase 8's
 * {@code MatchingDecision} will later expose.
 */
class CareerDirectionClassifierTest {

    private final CareerDirectionClassifier classifier = new CareerDirectionClassifier();

    @Test
    void strongRoleAndStrongAiMatchIsDirectFit() {
        assertEquals(CareerDirection.DIRECT_FIT, classifier.classify(true, true));
    }

    @Test
    void strongRoleWithoutAiMatchIsAdjacentFit() {
        assertEquals(CareerDirection.ADJACENT_FIT, classifier.classify(true, false));
    }

    @Test
    void weakRoleWithStrongAiMatchIsCareerTransitionOpportunity() {
        assertEquals(CareerDirection.CAREER_TRANSITION_OPPORTUNITY, classifier.classify(false, true));
    }

    @Test
    void weakRoleAndWeakAiMatchIsStretch() {
        assertEquals(CareerDirection.STRETCH, classifier.classify(false, false));
    }
}
