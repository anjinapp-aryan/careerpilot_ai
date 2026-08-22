-- Phase 2 — Career Intelligence roadmap: evidence-classified candidate AI/Agentic expertise.
--
-- Additive, nullable columns only on the existing candidate_profiles table — no new table, no
-- existing column touched. Gated end-to-end by candidate.ai-expertise.enabled (default false,
-- inline @Value, no application.yml entry — same convention as this table's other flags): with
-- the flag off, CandidateProfileService never writes these columns, so they stay NULL for every
-- row regardless of how many profiles are (re)generated.
--
-- ai_expertise_level / agentic_ai_expertise_level store the AiExpertiseLevel enum name
-- (NONE/FAMILIAR/PRACTITIONER/EXPERT) as plain text, matching the existing seniority_level
-- column's convention (no DB-level enum type). ai_evidence stores the raw, LLM-extracted,
-- resume-grounded AiEvidenceEntry list the two levels above were deterministically derived from.
ALTER TABLE candidate_profiles
    ADD COLUMN IF NOT EXISTS ai_expertise_level VARCHAR(20),
    ADD COLUMN IF NOT EXISTS agentic_ai_expertise_level VARCHAR(20),
    ADD COLUMN IF NOT EXISTS ai_evidence JSONB;
