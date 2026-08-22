-- Phase 3 — Career Intelligence roadmap: canonical structured skills/technologies per job.
--
-- Additive, nullable column only on the existing jobs table — no existing column touched, no
-- relational skill/technology table added. The existing flat `skills` (comma-joined text) column
-- remains authoritative for all pre-Phase-3 consumers and is entirely unaffected by this column.
--
-- structured_skills stores the JSON-encoded StructuredSkillExtractor output (Phase 1's
-- TechnologyTaxonomy entries, deduplicated against the legacy JobScoring.SKILL_VOCABULARY hits
-- that represent the same technology) — computed at ingestion time in JobNormalizer, not read time.
ALTER TABLE jobs
    ADD COLUMN IF NOT EXISTS structured_skills JSONB;
