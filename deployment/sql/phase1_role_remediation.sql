-- =====================================================================================
-- Phase 1 role remediation — MANUAL, REVIEWED-NOT-EXECUTED. Not a Flyway migration.
-- =====================================================================================
-- Context: before Phase 1 every public registration produced role='OWNER', and the
-- platform-admin endpoints accepted OWNER|ADMIN, so every user was a platform admin.
-- After Phase 1 only role='ADMIN' passes platform-admin checks; registration yields 'USER'.
-- Existing rows are NOT changed by the deploy. Existing OWNER users simply lose platform-admin
-- access. OWNER stays valid as a legacy org-level role (no platform privileges).
--
-- BEFORE deploying Phase 1 you MUST promote the real platform admin(s) (section B),
-- otherwise nobody can reach /api/admin/*, job-discovery maintenance, or the admin UI.
--
-- Run section A (read-only) first. Section B is commented out; run only after a human approves
-- the exact list of accounts. Take a Neon branch/backup first. Run in a transaction and
-- check the row count before COMMIT.
-- =====================================================================================

-- ---------- SECTION A: read-only impact report ----------
SELECT role, status, count(*) AS users FROM users GROUP BY role, status ORDER BY role, status;

-- Candidate platform admins: earliest-created OWNER per organisation, plus the oldest users overall.
SELECT id, email, role, org_id, created_at
FROM users
WHERE role IN ('OWNER','ADMIN')
ORDER BY created_at
LIMIT 50;

-- Accounts that would LOSE platform-admin access on deploy (all current OWNERs):
SELECT count(*) AS owners_losing_platform_admin FROM users WHERE role = 'OWNER';

-- ---------- SECTION B: promote (REQUIRES EXPLICIT HUMAN APPROVAL — keep commented) ----------
-- Replace the email below with the approved platform administrator(s). Exact match only.
-- BEGIN;
--   UPDATE users SET role = 'ADMIN'
--   WHERE lower(email) = lower(:'admin_email')       -- psql: \set admin_email 'you@example.com'
--     AND role IN ('OWNER','USER');
--   -- expect exactly the number of approved accounts:
--   SELECT id, email, role FROM users WHERE role = 'ADMIN';
-- COMMIT;   -- or ROLLBACK;

-- ---------- SECTION C: optional demote (ALSO REQUIRES APPROVAL — keep commented) ----------
-- Normalise legacy OWNERs to USER only if you decide org-level OWNER has no meaning.
-- Not required for security: OWNER already has no platform privileges after Phase 1.
-- BEGIN;
--   UPDATE users SET role = 'USER' WHERE role = 'OWNER' AND lower(email) <> lower(:'admin_email');
-- COMMIT;

-- Note: issued JWTs embed the role claim, so a promoted admin must log in again (or wait for the
-- access token to expire) before the new role takes effect; demotions likewise.
