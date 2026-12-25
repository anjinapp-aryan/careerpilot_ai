# Phase 1 FIX notes (response to AGENT_F_QA_REPORT)

Backend edits were already present in HEAD (committed as "phase 0" after the pause); this session added nginx + frontend tests.

| Defect | Change | Tests |
|---|---|---|
| H1 | `RateLimitPaths.path(request)` (servletPath+pathInfo, else requestURI minus context path; collapses `//`, trailing `/`, `;params`) used by `RateLimitFilter` and `UserRateLimitInterceptor`; `exempt()` now exact `/api/diagnostics` or `/api/diagnostics/…`. nginx `deployment/nginx/careerpilot.conf`: `X-Forwarded-Prefix`, `X-Forwarded-Host`, `Forwarded` cleared in both proxied locations. | `ForwardedPrefixRateLimitBypassQaTest` flipped (login 5/min, AI 15/min with header), `RateLimitPathsPathTest` new, `ClientIpSpoofQaTest` exempt look-alike now limited |
| M1 | `AuthService.login`: non-ACTIVE → same generic 401 after password check; audit reason `account_not_active` via exception cause (`AuthController`). | `AuthSessionLogicQaTest.suspendedUserLoginIsNowRejected` |
| M2 | `ApplicationSubmissionController.queue(AuthenticatedUser)` → `service.queue(userId)` → new repo `findByUserIdAndStatusInOrderByCreatedAtDesc`. Response shape unchanged. | `QueueScopeQaTest`, updated controller/service tests |
| M3 | `RateLimitSupport.Peek.oversized`; `RateLimitFilter` returns 413 for login/register bodies > 8 KiB. | `RateLimitFilterTest`, `AuthSessionLogicQaTest`, Forwarded test (413) |
| M4 | `GlobalExceptionHandler`: 400 for unreadable body/type mismatch/missing param/part, 405, 415, 404 (no resource); generic 500 fixed text (detail logged); ISE/IAE/Security messages kept unless internal-looking (sql/constraint/java./org./exception…), `ConstraintViolation` generic. JSON shape unchanged. `server.error.include-message` NOT changed (skipped). | `ErrorLeakQaTest` flipped, `GlobalExceptionHandlerTest` updated |
| M5 | `lib/auth.ts`: `readPersistedAuth`/`adoptPersistedAuth` + `storage` listener; `lib/api.ts` `refreshAccessToken` adopts a newer persisted pair (or mirrors a logout) before sending, and on a refusal adopts instead of `expireSession`. `copilotStream` shares `refreshAccessToken`, so covered. | 4 new vitest cases in `api.refresh.test.ts` |
| M6 | `RefreshTokenService`: WARN logs (userId/familyId, no tokens) for reuse, inactive-user revocation and revoke-all, independent of `SECURITY_AUDIT_ENABLED`; AuditService writes kept. | covered by existing rotation tests |
| L1 | `JwtAuthFilter`: missing sub/org/role → rejected; catches `RuntimeException` → context cleared → 401. | `JwtAndAuthFilterQaTest` two PROOF tests flipped |
| L-lake | SKIPPED: `Dashboard.tsx:390` calls `/api/jobs/discovery/lake/status` for all users; restricting would break it. |  |

Other QA Lows (L2–L13) not touched. C1 (committed .env) left to architect.

## Results
- Full backend: 3537 run, 0 failures, 4 errors = the 4 Docker/Testcontainers baseline classes only.
- Frontend: `tsc --noEmit` clean; vitest 13 files / 135 tests pass.
