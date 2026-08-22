package ai.careerpilot.jobdiscovery;

import ai.careerpilot.domain.Job;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Phase 7 — Career Intelligence roadmap. The sixth link in {@code JobMatchingService}'s bounded-
 * booster chain, same shape as every booster before it: additive, hard-capped, never a second
 * ranking engine. Rewards a direct-employer-ATS posting over an aggregator repost — but only as a
 * small secondary signal.
 *
 * <p><b>Conservative, documented defaults — not fabricated weights.</b> No provider-specific
 * measured data (freshness/duplicate-rate/failure-rate) exists in this repository yet to justify a
 * more granular scale, so the mapping is intentionally simple and ordinal: {@code DIRECT_ATS}
 * {@value #DIRECT_ATS_BOOST}, {@code TRUSTED_AGGREGATOR} {@value #TRUSTED_AGGREGATOR_BOOST},
 * {@code REMOTE_BOARD}/{@code UNKNOWN} {@code 0}. Revisit only once real per-provider quality
 * evidence (§ Phase 1's own provider audit) exists — do not invent finer distinctions now.
 *
 * <p><b>Hard cap enforced in code</b>, same discipline as {@link AiAlignmentBooster}: {@link
 * #MAX_BOOST} is a real ceiling on {@link #computeBoost}'s output, not a convention. {@code
 * DIRECT_ATS_BOOST} is deliberately well under {@code scoreV2}'s dominant skill/role weights (40%
 * + 25%) so source quality can never override a genuine mismatch — it only ever nudges between
 * otherwise-comparable jobs.
 */
@Component
public class SourceQualityBooster {

    public static final int MAX_BOOST = 3;
    static final int DIRECT_ATS_BOOST = 3;
    static final int TRUSTED_AGGREGATOR_BOOST = 1;

    private final SourceQualityClassifier classifier;
    private final boolean enabled;

    public SourceQualityBooster(SourceQualityClassifier classifier,
                                @Value("${jobs.matching.source-quality-boost.enabled:false}") boolean enabled) {
        this.classifier = classifier;
        this.enabled = enabled;
    }

    public boolean isActive() {
        return enabled;
    }

    /** Bounded [0, {@value #MAX_BOOST}] — never negative, per the "no fabricated penalty" principle. */
    public int computeBoost(Job job) {
        if (job == null) return 0;
        SourceQuality quality = classifier.classify(job.getSource());
        int raw = switch (quality) {
            case DIRECT_ATS -> DIRECT_ATS_BOOST;
            case TRUSTED_AGGREGATOR -> TRUSTED_AGGREGATOR_BOOST;
            case REMOTE_BOARD, UNKNOWN -> 0;
        };
        return Math.max(0, Math.min(MAX_BOOST, raw));
    }
}
