package ai.careerpilot.jobdiscovery;

/**
 * Phase 7 — Career Intelligence roadmap. How trustworthy a job's origin is, independent of its
 * content. A secondary ranking signal only — see {@link SourceQualityBooster}'s own javadoc for
 * why it can never dominate a skill/role mismatch.
 */
public enum SourceQuality {
    /** Posted directly by the employer's own ATS (Greenhouse/Lever/Ashby/SmartRecruiters/Workday). */
    DIRECT_ATS,
    /** A keyed, established broad job-search API (Adzuna, Jooble). */
    TRUSTED_AGGREGATOR,
    /** A keyless remote/niche job board (RemoteOK, Arbeitnow, AI Dev Jobs). */
    REMOTE_BOARD,
    /** Everything else, including every permanent dark-stub provider — the safe fallback. */
    UNKNOWN
}
