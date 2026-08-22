package ai.careerpilot.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "jobs")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class Job {
    @Id @GeneratedValue
    private UUID id;

    @Column(name = "org_id") private UUID orgId;
    @Column(nullable = false) private String title;
    @Column(nullable = false) private String company;
    private String location;
    @Column(nullable = false, columnDefinition = "text") private String description;
    @Column(name = "salary_range") private String salaryRange;
    private String source;
    @Column(name = "external_url") private String externalUrl;
    @Column(name = "posted_at") private Instant postedAt;

    // ── Phase 2 Job Discovery metadata (all nullable; populated only for ingested jobs) ──
    @Column(name = "external_id") private String externalId;
    private String country;
    private String city;
    @Column(name = "salary_min") private BigDecimal salaryMin;
    @Column(name = "salary_max") private BigDecimal salaryMax;
    private String currency;
    private Boolean remote;
    @Column(columnDefinition = "text") private String skills;
    @Column(name = "source_url", length = 1000) private String sourceUrl;
    @Column(name = "posted_date") private Instant postedDate;

    // ── Recommendation-engine enrichment (all nullable; keyword-derived at ingest) ──
    @Column(name = "remote_type") private String remoteType;            // REMOTE | HYBRID | ONSITE
    @Column(name = "sponsorship_available") private Boolean sponsorshipAvailable;
    // Global Job Discovery Expansion: richer signal alongside the boolean above (never a
    // replacement) — CONFIRMED | MENTIONED | UNKNOWN | NOT_SUPPORTED. Nullable; unset until
    // re-enriched under career.international.visa-signal.enabled.
    @Column(name = "sponsorship_status") private String sponsorshipStatus;
    @Column(name = "relocation_support") private Boolean relocationSupport;
    @Column(name = "company_size") private String companySize;          // STARTUP | SMB | MID | ENTERPRISE
    @Column(name = "required_experience") private Integer requiredExperience;
    // Industry/job-family classification (keyword-derived at ingest; drives the quality filter).
    @Column(name = "job_family") private String jobFamily;              // TECH | MARKETING | SALES | HR | RECRUITER | SUPPORT | FINANCE | OTHER

    /**
     * Phase 3 — canonical {@code List<ai.careerpilot.jobdiscovery.StructuredSkill>}, JSON-encoded.
     * Additive alongside the existing flat {@link #skills} (CSV), which remains authoritative for
     * every pre-Phase-3 consumer and is untouched by this field. Null on any job not yet processed
     * by {@code StructuredSkillExtractor} (e.g. rows persisted before this column existed).
     */
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "structured_skills", columnDefinition = "jsonb")
    private String structuredSkillsJson;

    /**
     * Phase 4 — persisted {@code JobIntelligenceClassifier} output, computed once at ingestion
     * (see {@code JobNormalizer}) instead of recomputed on every read. {@code techDomains} is a
     * JSON array of {@code TechnologyDomain} names (e.g. {@code ["AI_ML","AGENTIC_AI"]});
     * {@code aiRelevance}/{@code agenticAiRelevance} hold a {@code JobRelevanceLevel} name
     * (NONE/MENTIONED/RELEVANT/CORE). All three are null on any job not yet processed by the
     * classifier (pre-Phase-4 rows, until backfilled) — read code must treat null as "not yet
     * computed", never as "confirmed NONE".
     */
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "tech_domains", columnDefinition = "jsonb")
    private String techDomainsJson;
    @Column(name = "ai_relevance") private String aiRelevance;
    @Column(name = "agentic_ai_relevance") private String agenticAiRelevance;

    /** Phase 4 — set once at first insert, never overwritten by a later upsert/merge. */
    @Column(name = "first_seen_at") private Instant firstSeenAt;
    /** Phase 4 — updated every time this job is re-confirmed by a fetch run (the "still live" signal). */
    @Column(name = "last_seen_at") private Instant lastSeenAt;

    /** Phase 7 — {@code SourceQuality} enum name, computed once at ingestion from {@link #source}. */
    @Column(name = "source_quality") private String sourceQuality;

    @CreationTimestamp @Column(name = "created_at", updatable = false) private Instant createdAt;
}
