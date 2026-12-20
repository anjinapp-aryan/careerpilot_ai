# Agent B — authorization, permitAll, IDOR/mass-assignment

Branch: `worktree-agent-a050f198eda9cdfef` (local only, nothing pushed/deployed). Matrix: `docs/android-readiness-audit/AUTHORIZATION_ENDPOINT_MATRIX.md`.

## Findings (all re-reproduced from source, not from the audit docs)
| # | Finding | Reproduced | Evidence (pre-change) | Root cause |
|---|---|---|---|---|
| 1 | `/api/enterprise/**` unauthenticated incl. enable/disable/sync/sync-all | Yes | SecurityConfig permitAll list; `EnterpriseConnectorController.java:40-62` | controller comment assumed "no-auth admin convention"; no role check |
| 2 | `/api/company-discovery/**` unauthenticated incl. approve/reject/run | Yes | same; `CompanyDiscoveryController.java:33-46` | same |
| 3 | `/api/diagnostics/**` public; leaks cross-tenant data and infra | Yes | `CareerMemoryDiagnosticsController` returns `topRemembered` (decisionType/value across ALL users); provider key presence/base URLs in `/diagnostics/ai`; queue/executor stats; browser validation results | permitAll for uptime monitoring |
| 4 | `/api/ai/health,/stats` public (provider configured/NOT_CONFIGURED = key presence) | Yes | `AiController.java:30-35` | permitAll |
| 5 | `/actuator/metrics,prometheus` exposed (management.include) | Reachable only to authenticated users (any role) | application.yml:117 | fell to `anyRequest().authenticated()` |
| 6 | Swagger permitAll regardless of profile | Partly: prod yml disables springdoc (application-prod.yml:19-27) so 404 in prod, but chain had no second control | — | single control |
| 7 | `POST /api/jobs` binds `Job` entity: client `id` => `save()` is a merge that overwrites any job row (other org's or global pool job), `orgId` re-owned | Yes (code path: `JobController:76` -> `JobService.create` sets orgId then `jobs.save(j)` with client id) | `@GeneratedValue` ids are not protected from client values on merge | entity as request body |
| 8 | `POST /api/applications` binds `Application` entity: client `id` merges onto another user's application and re-owns it; client `matchScore/atsScore`; `jobId`/`resumeId` unvalidated | Yes | `ApplicationController:40`, `ApplicationService.create` set userId/orgId but not id | entity as request body |
| 9 | `GET /api/jobs/by-ids` returns any job (incl. other orgs') by UUID | Yes | `JobService.getByIds` = `findAllById`; the comment "callers already restrict ids" was not enforced | missing tenant filter |
| 10 | `GET /api/jobs/{id}/enrichment`, `POST /api/jobs/{id}/enrich` ignore org | Yes | `JobAiEnrichmentService.getEnrichment/enrichOne` = `findById` | missing check |
| 11 | `WorkflowService.buildSelectedJobs` loaded any job id (other org's description sent to agent and stored in run state) | Yes | `WorkflowService.java:120` (pre-change) | missing org check (the optimization branch had it) |
| 12 | Cost/platform-wide ops open to any authenticated user: embeddings/enrich/dedup/discovery backfills, `POST /api/workflow/register` (global catalog), `POST /api/execution/validate-page` (SSRF primitive), `POST /api/daily-discovery/run` (runs for all users) | Yes | controllers have no role check | no authz layer |
| — | Resume download / version list ownership | **Not a finding** — `ResumeVersionService.download` checks resume owner and version owner | `ResumeVersionService.java:110-115` | |
| — | `/actuator/info` content | Not sensitive: no `info.*` / git contributors configured | application.yml | |
| — | Other `@RequestBody` types | All others are DTO records with no id/org/user fields (grepped); entity bodies were only `Job` and `Application` | | |

## Changes
- `security/SecurityConfig.java`: public list = `/api/auth/**`, `/actuator/health`, `/actuator/info`. ADMIN (`hasRole('ADMIN')`): `/api/enterprise/**`, `/api/company-discovery/**`, `/api/diagnostics/**`, `/api/ai/**`, `/actuator/**` (other than health/info), the job backfill/enrich/audit routes, `POST /api/daily-discovery/run`, `POST /api/workflow/register`, `POST /api/execution/validate-page`. Authenticated-any-role exception: `GET /api/diagnostics/application-submission` (the logged-in Jobs page uses it for feature detection). Swagger: permitAll unless profile `prod`, ADMIN in prod. Implemented via `filterChain(HttpSecurity, Environment)` bean parameter — **constructor/fields unchanged**, filter order unchanged (rateLimit before jwt).
- New DTOs `api/dto/CreateJobRequest`, `CreateApplicationRequest` (bean-validated; unknown props ignored). `ApplicationService.createFromRequest` validates job visibility (pool or own org -> else 404) and resume ownership (else 404), never takes scores; `create()` now also nulls `id`. `ApplicationService` constructor gained `JobRepository`, `ResumeRepository` (only Spring constructs it).
- `JobService.getByIds(orgId, ids)` (signature changed) filters foreign-org rows silently; new `requireVisible(orgId,id)` used by `/enrichment` and `/enrich`. Global discovered jobs (`org_id IS NULL`) stay readable by all, by design.
- `WorkflowService.buildSelectedJobs` gets the org guard.
- Tests: updated `JobServiceTest` (adapted to new signature + cross-org case; no assertion weakened).

## API compatibility
- Request bodies: web sends `{jobId,status}` for applications and `{title,company,location,description,salaryRange}` for jobs — still accepted. Applications: `matchScore`/`atsScore` from clients are now ignored (server-derived values). Jobs: `title/company/description` must be non-null (previously a null produced a 500 from the DB NOT NULL).
- Response shapes unchanged (entities still returned).
- **Behaviour changes for web users (needs coordination):**
  1. All ADMIN rules need `ROLE_ADMIN`. Registered users are `OWNER`, and the web `ADMIN_ROLES` set (`App.tsx:25`) is `{OWNER, ADMIN}`, so after this change OWNER users see the admin dashboard but its panels (diagnostics, AI providers, connector panel, backfill buttons, Operations Center, Browser Validation) get 403 until an account has role ADMIN. Frontend `ADMIN_ROLES` should become `ADMIN` only (not in my ownership).
  2. User-facing pages that read diagnostics degrade: `useObservability` (Dashboard, MissionDashboard, Workflow stage panel — `retry:false`, tone falls back to neutral), `AiMemory` diagnostics card (`{diagnostics && ...}`), `lib/applicationSubmission` is unaffected (kept authenticated). A purpose-built non-sensitive `/api/features` endpoint would be the clean replacement for `observability` health tones — recommended follow-up.
  3. `/api/ai/providers*` & `/router/status` were authenticated before, now ADMIN; only AdminDashboard uses them.
- `.claude/skills/run-careerpilot-ai/driver.mjs` (not edited): only probes `/actuator/health` (still public). Its `--e2e` flow was not checked for diagnostics calls beyond a grep (none found). `deployment/` scripts use only `/actuator/health`.
- Android: must not rely on `/api/diagnostics/*` or `/api/ai/*`.

## Tests (targeted, `mvn -o -B -q test -Dtest=...`)
`SecurityConfigAuthorizationTest` 7/7 (real SecurityConfig+real filters, catch-all probe: anonymous 401 on every protected route; USER and OWNER 403 / ADMIN 200 on all 33 admin routes; user-accessible routes 200; public list pinned; swagger open outside prod), `SecurityConfigProdProfileTest` 1/1 (swagger 401/403/200), `MassAssignmentAndTenantScopingTest` 9/9, `JobServiceTest` 4/4, `ApplicationControllerBulkTest` 5/5, `JobServiceCareerRelevanceTest` 7/7. Whole suite NOT run (per instructions); test sources compile.

## Remaining risks / not done
- `POST /api/jobs/discovery/run` stays authenticated-any-role because `Jobs.tsx:233` offers it to every user; it triggers a full provider fetch — abuse needs rate limiting (Agent E) or a server-side cooldown.
- `/api/jobs/discovery/lake/run` and the `/api/admin/*` controllers still use in-controller `OWNER|ADMIN` checks (Agent A); should move to ADMIN-only to match decision.
- Per-endpoint ownership of the ~170 "user-owned" endpoints was not individually audited (see matrix caveat). Unvalidated id references not reviewed: `OfferController` (jobId), `UsageRequest.storyId`, `InboundEmail.jobId`, `WorkflowRegistry execute` missionId, `CompanyIntelligenceController rollback`.
- `GET /api/resumes` returns the `Resume` entity incl. `s3Key` (own data only).
- `management.endpoint.health.show-details: when-authorized` shows details to any authenticated user (no `roles` configured); set `management.endpoint.health.roles=ADMIN` in application.yml (not touched).
- Application `status`/`priority` values are not allow-listed (pre-existing).
