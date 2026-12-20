# Android Gap Analysis

Gaps ranked by severity. "Blocker" means do not publish an Android build until closed. Source of each item is in the named workstream report.

## Blockers (security, shared with web)

| # | Gap | Evidence | Report |
|---|---|---|---|
| B1 | Every registered user is `OWNER` and passes admin checks | `AuthService.java:67`; five controllers accept OWNER | Security, Backend |
| B2 | Unauthenticated state-changing endpoints (`/api/enterprise/**`, `/api/company-discovery/**`) | `SecurityConfig.java:61-73` | Security, Backend |
| B3 | agent-service has no auth and nginx proxies `/agent/` (live exposure NOT VERIFIED) | `careerpilot.conf:88-89` | Security, AI |
| B4 | No refresh/logout/revocation; hourly forced re-login | `AuthController.java`, `application.yml:659` | all |
| B5 | No account deletion (Play policy) and no password reset | none found | Security, Play |
| B6 | No effective brute-force protection (limiter off; XFF spoofable) | `application.yml`, `careerpilot.conf` | Security, Infra |
| B7 | Mass assignment on `POST /api/jobs` and `/api/applications` (needs a test to confirm exploitability) | Backend report | Backend |

## Blockers (mobile functionality)

| # | Gap | Notes |
|---|---|---|
| M1 | Blocking workflow start/resume (up to 120 s), no idempotency key, no mid-run status | Retry can duplicate; timeout can desync DB vs agent |
| M2 | No push notifications (FCM) for human-approval pauses | |
| M3 | Production TLS nginx config not in repo | Cannot review or reproduce |
| M4 | No privacy policy page or Data safety inputs | Play requirement |

## High / medium

SSE: no heartbeat, event ids or resume. Raw JPA entities returned (`Resume` exposes `s3Key`, parsed text). Inconsistent error formats and three pagination styles; no API versioning or min-app-version endpoint. MinIO has no backup. Upload has no content validation. Capacitor: base URL compiled at build time, CORS origin, Blob downloads, `window.open`, localStorage token, touch drag. No crash reporting. Diagnostics endpoints public (57). Docker log rotation absent. Cost tracking (`usage_records`) not written.

## Reusable as-is

Bearer-JWT API for core flows (auth, jobs, applications, missions, resumes, Copilot); tenant model; Neon/Redis/MinIO; LangGraph agents (no duplication needed); 119 frontend tests, 102 agent tests, 3291 backend tests as a regression safety net.
