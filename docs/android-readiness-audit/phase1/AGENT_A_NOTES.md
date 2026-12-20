# Agent A — Role model & platform-admin authorization (Phase 1)

## Findings (all reproduced against source)
| # | Finding | Evidence (pre-fix) | Status |
|---|---|---|---|
| 1 | Public registration grants `OWNER` | `service/AuthService.java:67` `.role("OWNER")` | Reproduced, fixed → `USER` |
| 2 | OWNER passes "admin" checks → every user is platform admin | `ADMIN_ROLES = Set.of("OWNER","ADMIN")` in AdminStatsController:34, AdminCandidateProfileController:29, AdminJobIntelligenceController:26, RetentionController:29, JobDiscoveryController:45 | Reproduced, fixed |
| 3 | Global/costly job maintenance endpoints had **no** role check (any authenticated user) | `JobController`: `/embeddings/backfill`, `/enrich/backfill`, `/dedup/backfill`, `/{id}/enrich`, `/discovery/run`, `/discovery/audit`, `/discovery/backfill[/{provider}]` | Reproduced, fixed (ADMIN only) |
| 4 | RegisterRequest could carry a role | `AuthDtos.RegisterRequest` has no role field | Not reproduced (safe); pinned by test |
| 5 | A user can change own role | No endpoint/service mutates `User.role` (grep: only `AuthService` builder) | Not reproduced; pinned indirectly |
| 6 | Frontend admin gating accepted OWNER | `App.tsx:25`, `Sidebar.tsx:10`, `CommandPalette.tsx:22` | Fixed → ADMIN only (UI hint only; server is authoritative) |

Root cause: role strings were compared ad hoc in 5 controllers with OWNER included, and registration minted OWNER, so the "admin" set was everyone; the job-maintenance endpoints were never gated.

## Changes
- New `security/AdminGuard` (`isAdmin`, `require`): null → 401, non-ADMIN → 403 (`ResponseStatusException`, handled by `GlobalExceptionHandler`), exact case-sensitive `ADMIN`. All 5 duplicated `ADMIN_ROLES` sets removed.
- Guarded: all Admin* controllers, RetentionController (status+run), JobDiscoveryController `/run`, and 8 global endpoints in JobController. Left per-user: `/recommendations/rebuild`, `/recommendations/audit`, `/pool`, `/explain`, `/search/semantic` etc. Frontend does not call any of the newly-restricted endpoints (grepped `frontend/src`).
- `AuthService`: only `.role("OWNER")` → `.role("USER")`.
- Frontend: admin routes/nav/command palette now ADMIN only (`nav.ts` comment updated).
- `deployment/sql/phase1_role_remediation.sql`: read-only impact report + commented promote/demote. NOT executed, no Flyway migration.

## Tests (run: `mvn -o -B -q test -Dtest=AdminEndpointsAuthorizationTest,AuthRegistrationRoleTest,AuthServiceTest`)
- `AdminEndpointsAuthorizationTest` — 77 tests: 19 endpoints × {null→401, USER→403, OWNER→403, ADMIN passes} + exact-match test. 0 failures.
- `AuthRegistrationRoleTest` — 2 tests: registration persists `USER`; RegisterRequest has no role component and a `role:"ADMIN"` JSON property is ignored. 0 failures.
- `AuthServiceTest` (existing) — 2 pass.
Note: unauthenticated→401 at HTTP level is `SecurityConfig` (Agent B); here the guard's null-principal path is unit-tested. Tests are direct-controller (no Spring context) because the guard is a plain static check.

## Existing-data impact (READ BEFORE DEPLOY)
Production users are all `OWNER`. After deploy they lose access to every platform-admin endpoint and the admin UI nav (they keep all per-user features). Nobody is auto-promoted. **The real platform admin must be promoted to `ADMIN` via the manual script (section B) BEFORE deploy**, then re-login (JWT carries the role claim). Rollback = redeploy previous build; no data was altered.

## Remaining risks
- Other admin-ish surfaces still unguarded by role (out of scope/not role-checked today): `/api/diagnostics/*` (intentionally public), `/api/execution/*` ops/validate-page, `/api/daily-discovery/run` (and its coordinator null-userId bug), `ObservabilityController`, `/api/admin/*` outside those found. Recommend a follow-up sweep or path-level `hasRole('ADMIN')` in SecurityConfig (Agent B).
- `AuthRegistrationRoleTest` constructs `AuthService` with the current 6-arg constructor; Agent D's changes may need a merge fix.
- Frontend role check is cosmetic; stale JWTs keep old role until expiry.
