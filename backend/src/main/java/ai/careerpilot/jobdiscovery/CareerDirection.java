package ai.careerpilot.jobdiscovery;

/**
 * Phase 5 — explanatory-only career-direction category. Prepared here (enum + pure classifier)
 * because Phase 5's own tests need it; exposure via a {@code MatchingDecision} API object is
 * explicitly Phase 8 scope and is NOT built in this phase — nothing in {@code JobMatchingService}
 * persists or returns this value yet.
 */
public enum CareerDirection {
    DIRECT_FIT, ADJACENT_FIT, CAREER_TRANSITION_OPPORTUNITY, STRETCH
}
