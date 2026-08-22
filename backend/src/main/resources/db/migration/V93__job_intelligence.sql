-- Phase 4 — Career Intelligence roadmap: persist job intelligence at ingestion time instead of
-- recomputing it on every read.
--
-- Additive, nullable columns only on the existing jobs table — no existing column touched, no
-- destructive change, no rename. NULL on any pre-Phase-4 row until JobIntelligenceBackfillService
-- (idempotent, capped, safe to rerun — mirrors the existing embedding backfill pattern) processes it.
--
-- source_quality is deliberately NOT added here — it belongs to Phase 7 per the approved roadmap.
ALTER TABLE jobs
    ADD COLUMN IF NOT EXISTS tech_domains JSONB,
    ADD COLUMN IF NOT EXISTS ai_relevance VARCHAR(20),
    ADD COLUMN IF NOT EXISTS agentic_ai_relevance VARCHAR(20),
    ADD COLUMN IF NOT EXISTS first_seen_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS last_seen_at TIMESTAMPTZ;
