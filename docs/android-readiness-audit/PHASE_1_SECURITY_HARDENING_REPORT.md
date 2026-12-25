# Phase 1 - Shared Platform Security Hardening Report

Branch: `feature/android-platform`. Date: 2026-12-25. Scope: security and stability of the shared Web+Android backend only. No Capacitor, native Android, FCM, async-workflow redesign or Play work was started.

## 1. Executive summary

Code-level hardening is implemented, merged and tested. The independent QA pass found one Critical (outside code) and one High issue; the High issue and all Medium findings were then fixed and re-tested. **Final verdict: BLOCKED for closure** - not because of failing tests but because the Critical finding C1 (a real `.env` in public git history) cannot be fixed by code and needs the owner to rotate credentials. Everything else is PASS WITH LIMITATIONS (see section 10). Nothing was deployed; production data, roles and secrets were not touched.

## 2. Original audit findings: reproduced?

| Finding | Reproduced on current source | Status |
|---|---|---|
| Registration grants OWNER | Yes (`AuthService.java:67`) | Fixed: USER |
| Every user passes admin checks (5 controllers accept OWNER) | Yes | Fixed: `AdminGuard`, ADMIN only |
| 8 global job-maintenance endpoints open to any logged-in user | Yes | Fixed: ADMIN |
| `/api/enterprise/**`, `/api/company-discovery/**` unauthenticated incl. writes | Yes | Fixed: ADMIN |
| `/api/diagnostics/**`, `/api/ai/**` public, leaking cross-user data and provider config | Yes | Fixed: ADMIN (one user-facing diagnostics route kept for auth users) |
| Mass assignment via client `id` on POST /api/jobs, /api/applications | Yes (merge overwrote other org's rows) | Fixed: request DTOs |
| `GET /api/jobs/by-ids` no org scoping | Yes | Fixed |
| agent-service unauthenticated and proxied at `/agent/` | Yes (repo config) | Fixed: service token, nginx route removed, port unpublished. Live host NOT verified |
| No refresh/logout/revocation | Yes | Implemented (rotation, reuse detection, logout, logout-all) |
| Rate limiter off, in-memory, spoofable XFF | Yes | Redis-backed, default on, trusted-proxy resolver |
| Hourly forced re-login (60 min TTL, no refresh) | Yes | 15 min access + refresh |
| Mass-assign/IDOR in other endpoints | Partly (queue leak M2) | Fixed; Low items remain |
| Not reproduced | RegisterRequest never had a role field; no user-role self-update path | n/a |

## 3. Root causes
Role model conflated org-owner with platform-admin and per-controller copies of the check; `permitAll` used as a convenience for operational routes; JPA entities bound directly to request bodies; refresh-token table provisioned but never wired; limiter built single-VM and header-trusting; internal service trusted network position alone.

## 4. Before / after
Before: any registrant = admin; unauthenticated connector/diagnostic writes; public unauthenticated agent proxy; 60-minute irrevocable sessions; limiter off. After: least-privilege roles, deny-by-default admin routes (verified across 8 targets x 17 path variants x 8 methods), service-token agent, rotating refresh sessions, Redis limiter with fail-closed auth.

## 5. Files and modules changed (by workstream)
A: `security/AdminGuard`, admin controllers, `AuthService` role, `deployment/sql/phase1_role_remediation.sql`, frontend admin gating. B: `SecurityConfig`, `CreateJobRequest`/`CreateApplicationRequest` DTOs, job/application/workflow scoping. C: agent-service auth dependency, `AgentServiceWebClientFactory`, compose files. D: `JwtService`, `JwtAuthFilter`, `RefreshTokenService`, `AuthController`/`AuthService`, V95, frontend `api.ts`/`auth.ts`/`copilotStream.ts`. E: `security/ratelimit/*`, `RateLimitFilter`, `UserRateLimitInterceptor`, nginx. Fixes after QA: H1 path classification, M1-M6, JwtAuthFilter claim validation, `GlobalExceptionHandler`, queue scoping, multi-tab refresh adoption.

## 6. Database
One migration, `V95__refresh_token_sessions.sql`: additive columns and indexes on `refresh_tokens` (unused before). No role-changing migration; role remediation is a manual, unexecuted script. V95 was NOT applied to any database (no Postgres/Docker available); see DATABASE_MIGRATION_AND_ROLLBACK.md.

## 7. API and frontend compatibility impact
Login/register responses gain `refreshToken` (existing fields unchanged). New: `/api/auth/refresh|logout|logout-all`. Malformed requests now return 400 instead of 500. `POST /api/jobs`/`applications` require non-null title/company/description and ignore client scores. Non-admin users lose access to diagnostics/AI health/enterprise routes; Dashboard/Workflow health badges and the AiMemory diagnostics card show neutral/hidden for non-admins (L9, cosmetic). Existing sessions without refresh tokens log out on 401 as before. Pre-deploy access tokens are rejected (audience claim): one forced re-login for everyone.

## 8. Tests
See SECURITY_TEST_EVIDENCE.md. Backend 3537 run, 0 failures, 4 errors (Docker-dependent Testcontainers classes, unexecuted). Frontend 135/135, tsc clean, build OK. agent-service 148 passed, 1 skipped.

## 9. Independent QA
AGENT_F_QA_REPORT.md: 1 Critical, 1 High, 6 Medium, 13 Low. High and all 6 Medium fixed and re-tested (AGENT_FIX_NOTES.md). C1 open. Low items open: L2 logout/rotate race (needs Postgres to confirm), L3 `/api/admin/**` relies on `AdminGuard` only, L-lake (skipped: Dashboard needs it), L4 job-keyed pipelines lack org check (UUID guess required), L5 resumeId ownership on reassign, L6 AI rate class covers 7 patterns, L7 login timing/email enumeration, L8 diagnostics exempt from limiter, L9 non-admin UI cosmetic, L10 upload validation, L11 IPv6 /64 rotation and Redis-outage key flood, L12 refresh token in web localStorage, L13 verb-specific matchers.

## 10. Remaining risks
1. **C1 (Critical, conditional)**: commit `b476d9f3` on a public repo contains a `.env`; QA found its JWT secret identical to the current local one and a Neon URL with credentials. Rotate the JWT secret, Neon password and every other credential in that file. History rewrite needs separate approval and does not undo prior clones.
2. Live Oracle host not verified (TLS, nginx, ports, flags). Real Redis, Postgres/Flyway V95, nginx syntax and a full Spring boot not executed.
3. Access tokens remain valid up to 15 minutes after logout (stateless JWT).
4. Low findings above.

## 11. Git
Phase 1 commits on `feature/android-platform` (local HEAD `f2206cab` at report time); worktree branches `worktree-agent-*` are local only and can be deleted. Not merged to main, not deployed.

## 12. Deployment instructions (requires explicit approval; none performed)
1. Rotate JWT_SECRET and Neon credentials (C1). 2. Generate `AGENT_SERVICE_TOKEN` (`openssl rand -hex 32`), set on backend and agent-service containers. 3. Run the impact-report section of `deployment/sql/phase1_role_remediation.sql`, then promote the real platform admin to ADMIN (approval required). 4. Merge nginx changes by hand into the VM's certbot-managed file; remove `/agent/`. 5. Set `SECURITY_RATE_LIMIT_ENABLED`, trusted-proxy CIDRs and optional `REDIS_PASSWORD` (+`REDIS_URL`). 6. Deploy backend (Flyway applies V95), then frontend. 7. Warn users of one re-login. 8. Update any uptime monitor that polled `/api/diagnostics/**`.

## 13. Rollback
Redeploy previous images; V95 is additive (rollback SQL in DATABASE_MIGRATION_AND_ROLLBACK.md); unset `AGENT_SERVICE_TOKEN` requirement only by redeploying the prior backend and agent images together; restore the previous nginx file. Role changes (if approved) reverse via the script's demote section.

## 14. Production deployment requires explicit approval.
