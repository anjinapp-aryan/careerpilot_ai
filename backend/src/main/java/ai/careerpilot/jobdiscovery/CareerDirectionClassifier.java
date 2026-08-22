package ai.careerpilot.jobdiscovery;

import org.springframework.stereotype.Component;

/**
 * Phase 5 — pure, deterministic classification of {@link CareerDirection}. Never touches ranking,
 * never persists, never called by {@code JobMatchingService}'s scoring chain — explanatory
 * intelligence only, prepared ahead of Phase 8's {@code MatchingDecision} API surface.
 */
@Component
public class CareerDirectionClassifier {

    public CareerDirection classify(boolean strongRoleMatch, boolean strongAiDomainMatch) {
        if (strongRoleMatch && strongAiDomainMatch) return CareerDirection.DIRECT_FIT;
        if (strongRoleMatch) return CareerDirection.ADJACENT_FIT;
        if (strongAiDomainMatch) return CareerDirection.CAREER_TRANSITION_OPPORTUNITY;
        return CareerDirection.STRETCH;
    }
}
