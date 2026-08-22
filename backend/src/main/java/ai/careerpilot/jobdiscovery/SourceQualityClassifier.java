package ai.careerpilot.jobdiscovery;

import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Phase 7 — Career Intelligence roadmap. Deterministic, static per-provider source-quality
 * lookup — no I/O, no learned weights, no fabricated scoring. The mapping is built directly from
 * this repository's own provider inventory (each key is the exact string a {@code JobProvider}
 * implementation returns from {@code name()}, which is exactly what ends up in {@code
 * Job.source}): five real direct-ATS providers, two keyed trusted aggregators, three keyless
 * remote boards. Every other current or future source string — including all nine permanent
 * dark-stub providers, which never actually produce a job — resolves to {@link
 * SourceQuality#UNKNOWN}, the safe fallback, never guessed upward.
 */
@Component
public class SourceQualityClassifier {

    private static final Map<String, SourceQuality> BY_SOURCE = Map.of(
            "greenhouse", SourceQuality.DIRECT_ATS,
            "lever", SourceQuality.DIRECT_ATS,
            "ashby", SourceQuality.DIRECT_ATS,
            "smartrecruiters", SourceQuality.DIRECT_ATS,
            "workday", SourceQuality.DIRECT_ATS,
            "adzuna", SourceQuality.TRUSTED_AGGREGATOR,
            "jooble", SourceQuality.TRUSTED_AGGREGATOR,
            "remoteok", SourceQuality.REMOTE_BOARD,
            "arbeitnow", SourceQuality.REMOTE_BOARD,
            "ai-dev-jobs", SourceQuality.REMOTE_BOARD
    );

    /** Never throws, never returns null — an unrecognized or missing source is {@link SourceQuality#UNKNOWN}. */
    public SourceQuality classify(String source) {
        if (source == null) return SourceQuality.UNKNOWN;
        return BY_SOURCE.getOrDefault(source.trim().toLowerCase(), SourceQuality.UNKNOWN);
    }
}
