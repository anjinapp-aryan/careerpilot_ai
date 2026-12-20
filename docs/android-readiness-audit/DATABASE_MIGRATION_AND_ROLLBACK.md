# V95 — Refresh-token sessions: migration, verification, rollback

File: `backend/src/main/resources/db/migration/V95__refresh_token_sessions.sql` (V94 was the latest existing migration at branch time;
other agents' migrations must take V96+ — renumber if a collision appears on merge).

## What it does
Additive only, on the existing `refresh_tokens` table (created in V1, **no writer anywhere in the code before this change** — grep-verified, so no data to migrate):

| Column | Type | Notes |
|---|---|---|
| `family_id` | UUID NOT NULL DEFAULT `gen_random_uuid()` | default makes existing rows (if any) valid |
| `parent_id`, `replaced_by_id` | UUID NULL | rotation chain; deliberately **no FK** (retention job deletes independently) |
| `rotated_at`, `revoked_at`, `last_used_at` | TIMESTAMPTZ NULL | |
| `revoked_reason` | VARCHAR(32) NULL | LOGOUT, LOGOUT_ALL, REUSE_DETECTED, USER_INACTIVE, PASSWORD_CHANGE |
| `device_label` VARCHAR(100), `user_agent` VARCHAR(255) | NULL | |

Indexes: `idx_refresh_family(family_id)`, `idx_refresh_expires(expires_at)` (`idx_refresh_user` already exists from V1).
All statements use `IF NOT EXISTS`, so it is safe if applied by hand first (this repo has precedent for hand-applied migrations).
No ip column (client IP behind nginx is spoofable via `X-Forwarded-For`; not worth storing yet).

`RefreshToken` entity was updated to match exactly (Hibernate `ddl-auto: validate`): `family_id` is `nullable=false, updatable=false`; the rest nullable. `revoked` (V1) is reused as the "is revoked" flag.

## Verification — what was and was NOT run
Run here (no Docker, no PostgreSQL):
- `mvn -o test` full suite: 3330 tests; only 4 errors, all `Could not find a valid Docker environment` in pre-existing Testcontainers tests (`ApprovalServiceConcurrencyTest`, `ExecutionTimelineRecorderIntegrationTest`, `ApplicationExecutionRepositoryClaimForSubmitTest`, `ApplicationSubmissionSessionRepositoryClaimTest`). None relate to this change.
- Entity/repository compile; unit tests with in-memory fakes.

**Not run (cannot be claimed verified):** applying V95 to a real Postgres, Hibernate schema validation against the migrated schema, the JPQL bulk updates/`FOR UPDATE` on a real DB.

### Steps to verify (clean DB)
1. Start an empty Postgres 15+ with the `pgcrypto`/`vector` prerequisites the project already needs; boot the backend (`SPRING_PROFILES_ACTIVE=dev`) — Flyway applies V1…V95.
2. Expect log `Successfully applied … now at version v95` and a normal boot (Hibernate validate passes; a mismatch would fail startup with `Schema-validation: missing column …`).
3. `\d refresh_tokens` shows the 9 new columns and the two new indexes.
4. Smoke: `POST /api/auth/register` → response contains `refreshToken`; `SELECT token_hash, family_id FROM refresh_tokens;` shows a 64-hex hash (never the raw value). `POST /api/auth/refresh` with it → new pair; old row has `rotated_at` set. Replay old token after >5 s → family rows `revoked=true, revoked_reason='REUSE_DETECTED'`.

### Steps to verify (existing DB, e.g. a Neon branch — never production first)
1. `SELECT count(*) FROM refresh_tokens;` (expected 0; if >0, rows get a fresh random `family_id` each and remain valid/inert).
2. Take a Neon branch/backup, boot the new build against the branch, confirm Flyway reports v95 applied and the app starts.
3. Repeat the smoke steps above.
4. `ALTER TABLE … ADD COLUMN … DEFAULT gen_random_uuid()` rewrites the table in PG ≤ 10; on PG 11+ a volatile default also rewrites. The table is empty so the lock is momentary; it takes `ACCESS EXCLUSIVE` briefly — apply off-peak.

## Rollback
Application rollback is independent and safe: the previous build never reads/writes `refresh_tokens`, and Hibernate `validate` only checks columns the entity maps, so **extra columns do not break the old build**. Deploy the old jar and the new columns are simply ignored. (Old build issues no refresh tokens, so clients fall back to re-login on 401.)

Schema rollback (only if you must remove the columns; Flyway has no undo in Community edition, so run manually and then delete the history row or leave Flyway at v95 and forward-fix):
```sql
DROP INDEX IF EXISTS idx_refresh_family;
DROP INDEX IF EXISTS idx_refresh_expires;
ALTER TABLE refresh_tokens
    DROP COLUMN IF EXISTS family_id,
    DROP COLUMN IF EXISTS parent_id,
    DROP COLUMN IF EXISTS rotated_at,
    DROP COLUMN IF EXISTS replaced_by_id,
    DROP COLUMN IF EXISTS revoked_at,
    DROP COLUMN IF EXISTS revoked_reason,
    DROP COLUMN IF EXISTS last_used_at,
    DROP COLUMN IF EXISTS device_label,
    DROP COLUMN IF EXISTS user_agent;
-- Only if you want Flyway to re-apply V95 later:
-- DELETE FROM flyway_schema_history WHERE version = '95';
```
Dropping destroys session history (rotation chains/reasons) — all existing refresh tokens would then fail validation against the new build, which would not boot (entity maps the columns); only do this together with rolling the app back.
