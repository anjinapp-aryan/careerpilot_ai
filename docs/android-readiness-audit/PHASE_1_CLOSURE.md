# Phase 1 Closure

**Verdict: BLOCKED** (code complete and tested; closure gated on items only the owner can do).

Closure criteria (section 12 of the Phase 1 brief):

| Area | Outcome | Evidence | Met |
|---|---|---|---|
| Registration | USER default | `AuthRegistrationRoleTest` | Yes |
| RBAC | USER/ADMIN(+legacy OWNER) | `AdminEndpointsAuthorizationTest`, F matrix | Yes |
| Sensitive APIs | auth + ADMIN on connector/diagnostic/AI routes | `SecurityConfigAuthorizationTest` | Yes (Lows L3, L13) |
| Ownership | DTOs + scoping | `MassAssignmentAndTenantScopingTest`, `QueueScopeQaTest` | Mostly; L4/L5 Low open |
| Agent service | token auth, no public route in repo | pytest 148, F enumeration | Repo yes; live NOT verified |
| JWT | iss/aud/exp/sig, 15 min | `JwtAuthFilterTest`, QA | Yes |
| Refresh | rotation, expiry, reuse detection | `RefreshTokenServiceTest` | Yes vs fake repo; Postgres lock NOT verified |
| Logout | server-side family revoke | `AuthControllerSessionTest` | Yes; race L2 NV |
| Rate limiting | Redis-backed, fail-closed auth | unit tests | Yes vs mocks; real Redis NOT run |
| Proxy handling | trusted-proxy resolver | `ClientIpResolverTest`, QA | Yes in repo |
| Secrets | none hard-coded in current tree | F grep | **No: C1 committed `.env` in history** |
| Database | additive V95 | review | Not applied anywhere |
| Web regression | tsc, vitest 135, build | evidence file | Yes (no Playwright) |
| Security QA | independent review done, H+M fixed | AGENT_F_QA_REPORT, FIX_NOTES | Yes |

To reach PASS WITH LIMITATIONS: (1) rotate JWT secret, Neon password and all other credentials from the committed `.env`; (2) approve and run the role remediation after an impact report; (3) run the Docker-dependent tests, real-Redis IT and V95 against a clean and a populated Postgres; (4) verify the live VM (nginx `/agent/` removal, port bindings, trusted proxies). Phase 2 must not start before items 1 and 2.

Production deployment requires explicit approval. Not pushed beyond what the owner already pushed; not merged to main.
