-- Phase 7 — Career Intelligence roadmap: source-quality intelligence.
-- Additive, nullable column only. No existing column touched, no new table (a static per-provider
-- classifier — see SourceQualityClassifier — is sufficient; no admin-editable weight system exists
-- or is needed, per the approved Phase 7 scope).
ALTER TABLE jobs
    ADD COLUMN IF NOT EXISTS source_quality VARCHAR(20);
