# Phase 1 Security Test Evidence

All runs on the merged tree, Windows dev machine, Docker unavailable.

| Suite | Command | Result |
|---|---|---|
| Backend full | `mvn -o -B test` (decoded surefire XML) | 3537 run, 0 failures, 4 errors, 0 skipped |
| Frontend unit | `npx vitest run` | 135 passed (13 files) |
| Frontend types | `npx tsc --noEmit` | exit 0 |
| Frontend build | `npm run build` | success (earlier run, before the final multi-tab edits; not re-run after) |
| agent-service | pytest (venv outside repo, dummy key) | 148 passed, 1 skipped (/health public by design) |

The 4 backend errors are Testcontainers classes needing Docker: `ApprovalServiceConcurrencyTest`, `ExecutionTimelineRecorderIntegrationTest`, `ApplicationExecutionRepositoryClaimForSubmitTest`, `ApplicationSubmissionSessionRepositoryClaimTest`. Run later with Docker Desktop up: `cd backend && mvn -B test -Dtest="ApprovalServiceConcurrencyTest,ExecutionTimelineRecorderIntegrationTest,ApplicationExecutionRepositoryClaimForSubmitTest,ApplicationSubmissionSessionRepositoryClaimTest"`.

Not executed: real-Redis limiter test (`RedisRateLimitStoreIT`, needs `RATELIMIT_TEST_REDIS_HOST`), V95 against clean and populated Postgres, refresh row-lock under real Postgres (logout/rotate race L2), real nginx (`nginx -t`), full Spring context boot, Playwright e2e, any live-host check.

Security coverage by area: authorization (`AdminEndpointsAuthorizationTest`, `SecurityConfigAuthorizationTest`, `SecurityConfigProdProfileTest`, QA `PathVariantAuthorizationQaTest`), mass assignment/scoping (`MassAssignmentAndTenantScopingTest`, `QueueScopeQaTest`), JWT/refresh (`JwtAuthFilterTest`, `RefreshTokenServiceTest`, `AuthControllerSessionTest`, `AuthSessionLogicQaTest`, `JwtAndAuthFilterQaTest`), agent-service (`test_service_auth.py`, `test_qa_route_auth_enumeration.py`, `AgentServiceAuthHeaderTest`), rate limiting (`RateLimitFilterTest`, `ClientIpResolverTest`, `RateLimitServiceTest`, `ForwardedPrefixRateLimitBypassQaTest`, `ClientIpSpoofQaTest`), error handling (`ErrorLeakQaTest`, `GlobalExceptionHandlerTest`), frontend refresh (`api.refresh.test.ts`).

Test changes that altered pre-existing assertions (deliberate, not weakening): `AuditServiceTest` (no longer trusts client X-Forwarded-For), `RateLimitFilterTest`/`ClientIpSpoofQaTest` (oversized login body and `/api/diagnosticsX` no longer pass), `GlobalExceptionHandlerTest` (500 message generic), `JobServiceTest` (new `getByIds` signature + cross-org cases).
