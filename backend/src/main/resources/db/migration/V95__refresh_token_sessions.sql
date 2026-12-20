-- V95 — Refresh-token sessions (rotation families, reuse detection, revocation audit).
--
-- refresh_tokens has existed since V1 but has NO writer anywhere in the codebase (grep-verified
-- in Phase 1), so this migration is purely additive and safe on any existing database: it only
-- ADDs nullable columns / one NOT NULL column with a default, and ADDs indexes. Nothing is
-- dropped, renamed or rewritten. IF NOT EXISTS makes it re-runnable if it was applied by hand.
--
-- Only the SHA-256 hash of a refresh token is ever stored (token_hash, from V1). The raw value
-- exists only in the HTTP response that issued it.
--
-- parent_id / replaced_by_id are deliberately NOT foreign keys: the retention job deletes old
-- rows independently and a dangling pointer to a purged ancestor is harmless, whereas an FK
-- would force ordered deletes.
ALTER TABLE refresh_tokens
    ADD COLUMN IF NOT EXISTS family_id      UUID         NOT NULL DEFAULT gen_random_uuid(),
    ADD COLUMN IF NOT EXISTS parent_id      UUID         NULL,
    ADD COLUMN IF NOT EXISTS rotated_at     TIMESTAMPTZ  NULL,
    ADD COLUMN IF NOT EXISTS replaced_by_id UUID         NULL,
    ADD COLUMN IF NOT EXISTS revoked_at     TIMESTAMPTZ  NULL,
    ADD COLUMN IF NOT EXISTS revoked_reason VARCHAR(32)  NULL,
    ADD COLUMN IF NOT EXISTS last_used_at   TIMESTAMPTZ  NULL,
    ADD COLUMN IF NOT EXISTS device_label   VARCHAR(100) NULL,
    ADD COLUMN IF NOT EXISTS user_agent     VARCHAR(255) NULL;

CREATE INDEX IF NOT EXISTS idx_refresh_family  ON refresh_tokens(family_id);
CREATE INDEX IF NOT EXISTS idx_refresh_expires ON refresh_tokens(expires_at);
-- idx_refresh_user (user_id) already exists from V1.
