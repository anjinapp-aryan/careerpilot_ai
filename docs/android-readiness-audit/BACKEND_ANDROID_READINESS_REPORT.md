# Backend Android Readiness Report

Audit date: 2026-12-20. Repository: `d:\WORK_SPACE\careerpilot_ai`, branch `main`, working tree clean at start.
Method: static source audit of `backend/src/main/java/ai/careerpilot` and its configuration, plus one local run of the backend unit test suite. No existing file was modified, nothing was committed, deployed, or sent to the production system, and no secrets were read or printed. `CLAUDE.md` was used for orientation only; every claim below was re-checked in source, and the places where `CLAUDE.md` is out of date are listed in section 12.

Companion file: `API_COMPATIBILITY_INVENTORY.md` (all 301 endpoints, one row each, plus missing-endpoint and inconsistent-format lists).

Labels used throughout: **VERIFIED** (read in source, with file and line), **ASSUMPTION** (inferred, or depends on production state I could not see), **NOT VERIFIED** (not confirmed), **RECOMMENDATION**.

---

## 1. Bottom line

The existing REST API can serve an Android client for the core user journeys (register/login, jobs, applications, missions, resumes upload, Copilot chat) **without a rewrite**: it is stateless, uses a plain `Authorization: Bearer` JWT, JSON bodies, and the streaming Copilot is an ordinary authenticated POST that returns `text/event-stream`. CORS and CSRF are not obstacles for a native client.

It is **not ready to ship an Android app against as-is.** Four groups of issues need to be handled first:

1. **Session lifetime.** The access token expires after 60 minutes and there is no refresh endpoint, no logout, and no way to get a new token except re-entering the password. On a phone this means a forced login roughly hourly.
2. **Authorization holes that are independent of Android but become more exposed with a public app:**
   - Every self-registered user is created with role `OWNER` (`AuthService.java:67`), and the "admin" checks accept `OWNER` or `ADMIN` (`AdminStatsController.java:29`), so every user is an admin of the admin endpoints.
   - Several state-changing endpoints are `permitAll` with no checks (`/api/enterprise/**`, `/api/company-discovery/**`), and 57 diagnostics endpoints are unauthenticated.
   - Cost-bearing global operations such as `POST /api/jobs/discovery/run` need only a valid login.
3. **Missing mobile-specific endpoints:** token refresh, logout, password reset, `/me`, account deletion (a Google Play requirement), device/push registration, notifications, app-version/force-update, a proper health endpoint, and download of the original uploaded resume.
4. **Contract hygiene:** inconsistent error bodies, entities returned directly as JSON, three different pagination styles, and many untyped `Map` payloads. These are workable for a hand-written client but are fragile for a typed one.

Estimated scope: the missing auth endpoints and the authorization fixes are small to medium backend changes; none require an architectural change.

---

## 2. VERIFIED FACTS

### 2.1 Controllers and endpoints

- 63 source files contain `@RestController`; they declare **301** request-mapping methods (211 GET, 90 non-GET). The count was obtained two independent ways (script parse and a raw `grep` of mapping annotations) and both give 301. The full list is in `API_COMPATIBILITY_INVENTORY.md`.
- Controllers live in two layouts: central `api/` (about 34 controllers) and per-feature packages (`autopilot/api`, `execution/api`, `workflow/api`, `story/api`, `companyintel/api`, and so on).
- Identity reaches handlers through a custom argument resolver: a parameter of type `AuthenticatedUser(userId, orgId, email, role)` is filled from the security context (`CurrentUserResolver.java`, `AuthenticatedUser.java:5`). `CurrentUserResolver` returns `null` when unauthenticated; on `permitAll` routes that take the parameter this would be null (not observed to matter, none of the `permitAll` routes take it).

### 2.2 Authentication and JWT

- `POST /api/auth/register` and `POST /api/auth/login` return `AuthResponse{accessToken, tokenType, expiresInMinutes, userId, orgId, email, role, fullName}` (`AuthDtos.java`, `AuthController.java:28-46`). There is no refresh token in the response.
- The token is HS256 signed (`Keys.hmacShaKeyFor`), carries `sub=userId`, `iss=careerpilot`, `iat`, `exp`, and custom claims `org`, `email`, `role` (`JwtService.java:58-68`). TTL is a fixed 60 minutes (`application.yml:659`). The property `security.jwt.refresh-token-ttl-days: 30` (`application.yml:660`) is read by no code; the `refresh_tokens` table and `RefreshToken` entity exist (`V1__init.sql:152`, `domain/RefreshToken.java`) but have no repository usage or endpoint.
- `JwtAuthFilter` (`JwtAuthFilter.java:33-60`) only verifies the signature and expiry; it does **not** look the user up. Consequences: a disabled/deleted user keeps a valid token until expiry; role changes take effect only at next login; there is no revocation mechanism.
- `AuthService.login` (`AuthService.java:76-84`) checks the password only; it never checks `users.status` and has no lockout. BCrypt cost 12 (`SecurityConfig.java:43`). `register` hard-codes `emailVerified(false)` and never changes it (`AuthService.java:69`).
- Registration creates a new organization per user and sets `role("OWNER")` (`AuthService.java:53-67`).
- Invalid or missing token on a protected route yields a JSON 401 with `{timestamp,status,error,message}` (`RestAuthenticationEntryPoint.java:32-45`), which is a clean contract for a native client to react to.

### 2.3 SecurityConfig

- CSRF disabled, session policy `STATELESS` (`SecurityConfig.java:49-51`). Correct for a bearer-token API; no cookies or CSRF tokens are needed by Android.
- `permitAll` list (`SecurityConfig.java:61-73`): `/api/auth/**`, `/api/ai/health`, `/api/ai/stats`, `/api/diagnostics/**`, `/api/enterprise/**`, `/api/company-discovery/**`, `/actuator/health`, `/actuator/info`, `/v3/api-docs/**`, `/swagger-ui/**`, `/swagger-ui.html`. Everything else `authenticated()`. ASYNC/ERROR/FORWARD dispatches are permitted (`:60`), needed for SSE completion.
- Counting the inventory, **74 endpoints are unauthenticated**: 57 `/api/diagnostics/**` GETs, 9 `/api/enterprise/connectors/**` (5 POST, 4 GET), 4 `/api/company-discovery/**` (3 POST, 1 GET), `/api/ai/health`, `/api/ai/stats`, and the two auth endpoints.
- `@EnableMethodSecurity` is on (`SecurityConfig.java:22`) but a grep for `@PreAuthorize|@Secured|@RolesAllowed` across `src/main/java` finds no usage. Role checks are hand-written per controller.
- CORS (`SecurityConfig.java:81-96`): exact-origin list from `CORS_ALLOWED_ORIGINS` (default `http://localhost:5173`, `application.yml:673`), methods GET/POST/PUT/PATCH/DELETE/OPTIONS, allowed headers only `Authorization`, `Content-Type`, `Accept`, credentials allowed.
- Rate limiting: a real `RateLimitFilter` exists (`security/RateLimitFilter.java`), in-memory per-IP fixed window, 10/min for `/api/auth/*` and 120/min otherwise, but gated by `security.rate-limit.enabled` which defaults to **false** (`application.yml:661-666`, `RateLimitFilter.java:47`). Diagnostics and actuator are exempt. The client IP is the first value of `X-Forwarded-For` (`RateLimitFilter.java:96-101`), and nginx appends to the incoming header with `$proxy_add_x_forwarded_for` (`deployment/nginx/careerpilot.conf:70`), so a client can supply its own first entry and evade or poison the limiter when it is switched on.

### 2.4 Error response format

- `GlobalExceptionHandler` (`api/GlobalExceptionHandler.java`) produces `{timestamp, status(int), error, message}` for: `ResponseStatusException`, `NoSuchElementException`→404 (message replaced with the constant "Resource not found"), `SecurityException`→403, `IllegalStateException`→409, `IllegalArgumentException`→400, bean-validation→400 (first field error only), and a catch-all `Exception`→500 that echoes `e.getMessage()` (`:74-84`).
- The AI-outage 503 uses a different body: `status` is the string `"AI_PROVIDER_UNAVAILABLE"` and there is no `error` field (`:64-72`).
- The rate-limit 429 body is just `{"error":"..."}` (`RateLimitFilter.java:80-82`).
- Admin-guard 403 and feature-flag 404 responses have **empty bodies** (`AdminStatsController.java:78`, `ResumeController.java:77` and many more).
- The full list of format inconsistencies is in the inventory file under "Inconsistent response formats".

### 2.5 Pagination and versioning

- Three styles: Spring `Page<Job>` (`JobController.java:66,123,213`, params `page` 0-based and `size`, default 20); custom `RecommendedJobsResponse` (`:106`, params `page,size,filter`, legacy `limit`); `CareerTimelineResponse{entries,hasMore,enabled}` (`CareerTimelineController.java:28-39`). Most list endpoints (`/api/applications`, `/cards`, `/api/resumes`, `/api/missions`, `/api/copilot/conversations`, `/api/offers`) are **unpaginated**.
- **No API versioning of any kind.** All routes are `/api/...`; there is no `/v1`, no version header, no `Accept` versioning. A published Android app cannot be forced to upgrade and old app versions will break on any contract change.

### 2.6 Resume upload/download and storage

- Upload: `POST /api/resumes`, `multipart/form-data`, part name `file` (`ResumeController.java:39-43`). Limits: `spring.servlet.multipart.max-file-size: 10MB`, `max-request-size: 12MB` (`application.yml:82-85`); nginx `client_max_body_size 20m` (`careerpilot.conf:33`). The effective cap is 10 MB.
- There is **no content-type or extension validation** (`ResumeService.java:34-55`): any file type is stored. The bytes are held fully in memory (`S3StorageService.java:48`, `file.getBytes()`), then parsed with Apache Tika, and a parse failure silently sets empty text. The client-supplied filename is embedded in the S3 key (`S3StorageService.java:41`); S3 keys are not filesystem paths, so this is not path traversal, but it is unsanitized input.
- Storage is S3-compatible (MinIO on the internal Docker network); `S3StorageService` exposes only server-side `upload`, `uploadBytes`, `download`, `listKeysOlderThan`, `delete`. **No presigned URLs exist anywhere** (grep for presign found nothing), so no internal MinIO hostname is ever placed in an API response. This is good for mobile.
- Download: the only file download is `GET /api/resumes/{id}/versions/{versionId}/download?format=docx|txt` (`ResumeController.java:59-70`), which streams bytes through the backend with the auth header and verifies resume and version ownership (`ResumeVersionService.java:110-120`). The whole file is loaded into memory. There is **no endpoint to download the originally uploaded resume** and no resume delete endpoint.
- `GET /api/resumes` returns the raw `Resume` JPA entity (`ResumeController.java:45-48`), including `s3Key`, the whole `parsedText`, and two JSON blob columns (`domain/Resume.java:23-35`). That is a large payload per resume and leaks storage internals.

### 2.7 Copilot SSE endpoint

- `POST /api/copilot/stream`, body `{conversationId?, page, action?, message?, contextId?}`, `produces=text/event-stream`, returns an `SseEmitter` with a 180,000 ms timeout (`CopilotController.java:35,45-47`). Auth is the normal Bearer header because the request is a POST (the file's comment says the browser consumes it with `fetch`, not `EventSource`; the web client does exactly that, `frontend/src/lib/copilotStream.ts`).
- Events: `meta{conversationId,sources}`, repeated `delta{text}`, `done{conversationId,sources,provider}`, or `error{message}` (`CopilotController.java:65-83`). Errors after the stream starts are delivered as SSE events with HTTP 200, not as an HTTP error. On timeout the emitter completes silently (`:85`).
- There is **no heartbeat/keep-alive comment frame**, no `id:` fields, and no resume support (`Last-Event-ID` is not honored). If a turn goes quiet (for example during tool calls) the connection is idle.
- Proxy behaviour: nginx `/api/` location has `proxy_buffering off`, `proxy_read_timeout 180s`, HTTP/1.1 (`careerpilot.conf:65-82`), so streaming is not buffered. The 180 s nginx read timeout equals the emitter timeout, so very slow turns can be cut at the same moment by either.
- Tomcat is configured with 20 worker threads, 100 max connections, accept-count 20 (`application.yml:106-111`). An SSE response using `SseEmitter` releases the container thread, but the blocking setup phase (`streamTurn`, `CopilotController.java:55`) runs on the request thread.

### 2.8 Long-running requests

- Synchronous and long: `POST /api/workflows/run` and resume/ATS calls go through `AgentServiceClient`, which blocks on the agent service with a 120 s read timeout (`AgentServiceClient.java:40`, `application.yml:654`). `POST /api/resumes/{id}/analyze` is explicitly synchronous (`ResumeController.java:81-86`). `POST /api/jobs/discovery/run` runs the full multi-provider ingest in the request (`JobController.java:242-245`).
- Asynchronous with polling: resume tailoring, ATS optimization and the Phase 2D stages return a job record and are polled via `GET .../jobs/{jobId}` (inventory rows under `/api/resume/**`).
- Defaults of many Android HTTP clients (OkHttp 10 s read timeout) are far below these server timings.

### 2.9 OpenAPI / Swagger

- `springdoc-openapi-starter-webmvc-ui` 3.0.3 is a dependency (`pom.xml:22,117`). The `prod` profile turns off both `springdoc.api-docs` and `springdoc.swagger-ui` (`application-prod.yml:19-27`), and `careerpilot.env.example:843` sets `SPRING_PROFILES_ACTIVE=prod`. So in production there is **no OpenAPI document** (ASSUMPTION: that the live VM actually runs the `prod` profile; NOT VERIFIED). In non-prod profiles the docs are enabled and `permitAll`.
- There are essentially no OpenAPI annotations beyond defaults (not exhaustively checked), so an auto-generated spec would reflect raw entity shapes.

### 2.10 Dark feature flags

- The large majority of the platform is dark by default. Examples confirmed in code: `candidate.profile.enabled` default false (`application.yml:1455`), `resume.intelligence.center.enabled` false, `career.timeline.enabled` false, `offer.intelligence.enabled` false, the whole Phase 2D resume-tailoring chain, Daily Brief, company knowledge, story engine, application package/review/submission, autopilot, and browser execution. Flags that default to true in code: job enrichment, recommendation v2 and strict gate, job explain, job discovery, safety and approval gates, and the Phase 2D cache flags (full list produced by grepping `@Value("${...enabled:true}")`).
- Flagged endpoints answer in four different ways when off (404 empty body, 200 empty list, 200 with `enabled:false`, 409). See inventory rows marked "Conditional".
- **Which flags are on in production is NOT VERIFIED** (no access to the VM `.env`). Treat every "Conditional" endpoint as unavailable until confirmed.
- Always-on, non-flagged surface that an Android MVP can rely on: auth, dashboard, jobs (browse, discovered, recommended, by-ids), applications and Application Command Center, resumes list/upload/version download, missions, strategy, skill-gap, orchestrator, countries, Copilot, career memory read, interviews list, workflows (LangGraph run/resume/list), offers (empty when disabled). Their live behaviour was not executed in this audit.

### 2.11 Multi-tenant isolation

- Isolation is manual per service. Representative VERIFIED correct patterns: `JobService.get` filters by org (`JobService.java:201-204`); `ResumeService.getOrThrow` and `ResumeVersionService` compare `userId` (`ResumeService.java:61-65`, `ResumeVersionService.java:110-135`); `OfferController.get` compares user (`OfferController.java:51-58`); Workflow trace endpoints scope by `userId` and report other users' ids as 404 (`WorkflowTraceController.java`, `WorkflowTraceService.java:48-52`); execution endpoints pass `user.userId()` into the service. A complete per-endpoint isolation proof across all 301 methods was **not** performed.
- Defects found:
  1. `GET /api/jobs/by-ids` is not org-scoped: it calls `findAllById` for any ids the caller supplies (`JobController.java:91-102`, `JobService.java:213-216`). The code comment says callers are trusted to pass their own job ids, but nothing enforces it, so any authenticated user can read any job row by UUID, including other organizations' manually added jobs.
  2. `POST /api/applications` and `POST /api/jobs` bind the JPA entity directly from the request body (`ApplicationController.java:39-43`, `JobController.java:75-78`). The service overwrites `userId`/`orgId` but not `id` (`ApplicationService.java:20-25`, `JobService.java:196-199`), and `Application.id` and `Job.id` are `@Id @GeneratedValue` (`domain/Application.java:15`, `domain/Job.java:17`). If a client supplies an existing `id`, Spring Data `save` will treat the entity as detached and merge it, which would overwrite a row it does not own. **I did not execute this**, so it is an unconfirmed risk (ASSUMPTION about Hibernate's merge behaviour here) and should be tested before any public release.
  3. Role model: every registered user is `OWNER` (`AuthService.java:67`) and `ADMIN_ROLES = {"OWNER","ADMIN"}` (`AdminStatsController.java:29`; same in `AdminCandidateProfileController.java:29`, `AdminJobIntelligenceController.java:26`, `JobDiscoveryController.java:45`, `RetentionController.java:29`). The role gate therefore does not separate admin from ordinary users.
  4. Global maintenance operations take only a valid login: `POST /api/jobs/discovery/run`, `/discovery/backfill`, `/discovery/backfill/{provider}`, `/embeddings/backfill`, `/enrich/backfill`, `/dedup/backfill`, `GET /api/jobs/discovery/audit` (`JobController.java:152-170,201-206,242-280`). These trigger external API calls and LLM spend on a 1-vCPU host.
  5. Unauthenticated writes: `POST /api/enterprise/connectors/{id}/enable|disable|sync|sync-all|sync-failed` (`EnterpriseConnectorController.java:40-65`) and `POST /api/company-discovery/{id}/approve|reject|run` (`CompanyDiscoveryController.java:33-47`) are `permitAll` and the controllers contain no auth check. Their own javadoc states this is intentional ("no-auth, admin-management convention"), but on a public internet host this lets anyone enable or disable connectors and trigger outbound probing.
  6. Authenticated users can read `/actuator/metrics` and `/actuator/prometheus` (exposed in `application.yml:113-117`, not in `permitAll`, so `anyRequest().authenticated()` applies). Whether nginx forwards `/actuator` at all is NOT VERIFIED (the config only proxies `/api/` and `/agent/`).

### 2.12 Browser-only assumptions and the CORS misconception

- CORS is enforced by browsers. A native Android app using OkHttp/Retrofit sends no `Origin` header and ignores `Access-Control-*` response headers, so the CORS allow-list (`SecurityConfig.java:81-96`) neither helps nor blocks it. **Do not add the Android app to `CORS_ALLOWED_ORIGINS` and do not loosen CORS for it.** Setting `*` would only weaken the web app.
- CORS **would** matter if Android used a WebView-based shell (Capacitor/Cordova/React Native Web) because those send an `Origin` such as `https://localhost` or `capacitor://localhost`; the origin would then need an explicit entry.
- Browser-shaped choices in the current API, none of which block a native client but worth knowing: the Copilot stream is a POST SSE read via `fetch` (web) so a native client needs an SSE library that supports POST (OkHttp-SSE can with a custom request) or a hand-rolled line reader; the web client stores the JWT in `localStorage` (not a backend matter); the frontend treats any 401 as session expiry and logs out (`frontend/src/lib/api.ts`), which on mobile is the same forced-relogin problem as 2.2.
- Cleartext: nginx in the repo listens on port 80 with TLS "added by certbot" (`careerpilot.conf:28-30`). Android 9+ blocks cleartext HTTP by default; the production site is documented as `https://careerpilot-ai.duckdns.org`. TLS on the live VM was not probed (NOT VERIFIED).
- Date/time format: Boot 4 default Jackson serialization of `Instant` is believed to be ISO-8601 strings, but I did not run the API (NOT VERIFIED).

### 2.13 Tests

- Command run: `mvn -o -B -DskipTests=false test` in `backend/` using the Maven 3.9.12 distribution found under `~/.m2/wrapper` (no `mvn` on the shell `PATH`; the `PATH` entry pointing at `I:\Software\...` does not exist on this machine). Offline mode (`-o`) used so no network or remote database was involved; no `DATABASE_URL`/`JWT_SECRET` variable was set in the shell. JDK: Java 25.0.3.
- Result (surefire summary, `[ERROR] Tests run: 3295, Failures: 0, Errors: 4, Skipped: 0`, build time about 1m24s):
  - **Executed: 3295. Passed: 3291. Failed (assertion): 0. Errors: 4. Skipped: 0.**
  - The 4 errors are the Testcontainers-backed integration tests, which could not start because Docker Desktop is not running on this machine (`failed to connect to the docker API at npipe:////./pipe/dockerDesktopLinuxEngine`; Testcontainers' `DockerClientProviderStrategy` failed): `ApprovalServiceConcurrencyTest`, `ExecutionTimelineRecorderIntegrationTest`, `ApplicationExecutionRepositoryClaimForSubmitTest`, `ApplicationSubmissionSessionRepositoryClaimTest`. This is an environment limitation, not a code defect, and I did not alter the tests or re-run them with Docker.
  - Build result: `BUILD FAILURE` solely because of those 4 errors.
- The test run wrote to `backend/target/` (build output, git-ignored). `git status` showed only the new `docs/android-readiness-audit/` directory as untracked.
- Important limit: the repository has no `@SpringBootTest` (its own tests state a "no-@SpringBootTest convention"), so nothing exercises the real `SecurityFilterChain` (permitAll list, JWT filter wiring, CORS) end to end. There are unit-level tests for `GlobalExceptionHandler`, `RateLimitFilter` and a few controllers, but the green result gives no assurance about the authentication, authorization or CORS behaviour described above, and `permitAll` exposure of the 74 endpoints is untested.

---

## 3. Endpoint classification summary (details in the inventory)

| Class | Count | Meaning |
|---|---|---|
| Ready as-is (typed, authenticated, always on) | about 60 | Dashboard, mission/strategy/skill-gap, countries, application cards, jobs, copilot conversations |
| Ready but returns entities or untyped maps | about 12 plus parts of others | Works but couples the app to DB schema |
| Conditional on dark flags | about 100 | Usable only if the flag is on in production (not verified) |
| Not for mobile (diagnostics, admin, operations) | about 73 | Should never be called by the app |
| Security blocker/concern | 24 | Unauthenticated writes (13 rows in the open admin groups) and open global job operations (11) |

(Counts are from the inventory generator and are indicative because the Android-compatibility label is a rule-based classification, not a per-endpoint manual review.)

---

## 4. Missing mobile endpoints (VERIFIED absent)

Refresh token, logout/revoke, forgot/reset password, email verification, OAuth/social sign-in, `/me` (current user), change password, account deletion, device/push-token registration, notifications feed, app version/force-update/remote config, a dedicated public API health endpoint, original-resume download, resume delete. Evidence and suggested routes are tabulated in the inventory file. In addition, there is no per-device session list and no audit of token use.

---

## 5. ASSUMPTIONS (not confirmed by running anything)

1. Production runs `SPRING_PROFILES_ACTIVE=prod` (so Swagger is off and logging is quiet). Taken from `careerpilot.env.example:843` and `docker-compose.yml` using `env_file`.
2. Production flag values equal the code defaults (all dark features off). Not verified; the VM `.env` was deliberately not read.
3. nginx on the VM matches `deployment/nginx/careerpilot.conf` and has TLS from certbot.
4. Jackson serializes `Instant` as ISO-8601 and `Page<T>` as `PageImpl`-shaped JSON; the Spring Data PageImpl JSON shape is documented by Spring as not a stable contract.
5. A client-supplied `id` on `POST /api/applications` / `POST /api/jobs` leads to a merge into an existing row (see 2.11 item 2).
6. The catch-all exception handler turns framework 400/405/415 conditions into HTTP 500 (see inventory "Inconsistent response formats" item 3), because it handles `Exception` and no `ResponseEntityExceptionHandler` is extended.
7. The mobile product scope is the same domain (jobs, resumes, applications, missions, Copilot) as the web app.

---

## 6. RECOMMENDATIONS

### Blockers (do before an Android release)
1. **Add refresh + logout.** Issue a rotating, hashed refresh token on login/register; add `POST /api/auth/refresh` and `POST /api/auth/logout`; the `refresh_tokens` table and the 30-day TTL property already exist. Consider a shorter access TTL once refresh exists. On the Android side, store tokens in encrypted storage and refresh on 401 with a single-flight lock.
2. **Fix the role model.** New users should not be `OWNER` of an admin scope. Either give self-registered users a non-admin role (and keep the org-owner concept separate) or make admin checks use a distinct `ADMIN`/`PLATFORM_ADMIN` role that registration never assigns. Move the duplicated `ADMIN_ROLES` checks into one reusable guard (or `@PreAuthorize`, since method security is already enabled).
3. **Close the unauthenticated write surface.** Remove `/api/enterprise/**` and `/api/company-discovery/**` from `permitAll` (or at least the POST routes) and require the admin role. Decide separately whether `/api/diagnostics/**` (57 endpoints) should stay public; if monitoring needs it, restrict by network or a shared secret rather than leaving it open on the internet.
4. **Gate the global job maintenance endpoints** (`/api/jobs/discovery/*`, `/embeddings/backfill`, `/enrich/backfill`, `/dedup/backfill`) to admin.
5. **Fix `GET /api/jobs/by-ids`** to restrict to jobs the user may see, and **stop binding JPA entities** on `POST /api/applications` and `POST /api/jobs` (use request DTOs, ignore client `id`). Add a test that attempts cross-tenant id overwrite.
6. **Account deletion** endpoint (store policy) that also removes S3 objects and per-user rows, and a password-reset flow (needs an email sender, which does not exist today).
7. **Introduce API versioning and a minimum-version mechanism** (`/api/v1/...` or an `X-API-Version`/`X-App-Version` header plus `GET /api/app/config` returning min supported version and server-driven flags). Without it, old installed apps cannot be retired safely.

### Should do
8. Standardize the error envelope (one shape for 400/401/403/404/409/429/500/503, include a stable machine-readable `code`), return bodies for 403/404, make the AI-outage `status` an integer, and add handlers for malformed JSON, missing params, type mismatch and upload-too-large so they return 4xx not 500. Stop echoing raw exception messages in the 500 body.
9. Add upload validation (allow-list PDF/DOCX/TXT by content sniffing, not only the declared type) and consider streaming the upload to S3 instead of `getBytes()`. Add `GET /api/resumes/{id}/download` and `DELETE /api/resumes/{id}`. For large downloads consider short-lived presigned URLs, but only if the S3 endpoint is made publicly reachable and its hostname is a public name (today it is the internal Docker host, so presigned URLs would be unusable without extra work).
10. Add paging (and a shared `{items,page,size,total|hasMore}` envelope) to the unbounded list endpoints; return DTOs instead of entities for `Resume`, `Application`, `Job`.
11. SSE: send a periodic `:` comment heartbeat (for example every 15 s), add `id:` fields if resumability is wanted, and document that the Android client must use a long read timeout (at least 190 s) on that call only. Keep nginx `proxy_buffering off`.
12. Make the rate limiter safe to enable: trust only the proxy-appended `X-Forwarded-For` entry (or `X-Real-IP`), and key authenticated traffic by user id as well as IP. Then turn it on with the 10/min auth limit.
13. Make `JwtAuthFilter` (or a cache behind it) reject tokens for disabled users, and check `users.status` on login.
14. Publish a static OpenAPI spec for the Android contract even though Swagger is off in prod (generate it in CI from a non-prod profile).
15. Provide the notification channel the mobile app implies (device registration + FCM) as an additive feature; nothing in the current flag-gated Daily Brief or timeline pushes to clients.
16. Make the long synchronous endpoints (`/api/workflows/run`, `/api/resumes/{id}/analyze`) job-style (202 + poll) for mobile, or at minimum document 120 s+ expectations.
17. Verify TLS, nginx reachability of `/actuator/*` and the real production flag values on the VM before relying on any "Conditional" endpoint.

### Android client guidance
- Treat the Android app as a normal native client: no CORS changes, no cookies, `Authorization: Bearer`, HTTPS only, set per-call timeouts (default 30 s; 190 s for Copilot stream; about 130 s for workflow/analyze calls).
- Build the first release only against the always-on endpoints in section 2.10 and handle the four different "feature off" responses defensively.
- Parse the error body leniently (accept `status` as number or string; handle empty bodies on 403/404; handle `{error}`-only 429).

---

## 7. What was not done (limits of this audit)

- The application was not started and no endpoint was called; all behaviour is derived from reading code and config.
- Each of the 301 endpoints was enumerated and classified, but request/response JSON field-level shapes of the DTOs and entities were not inspected one by one.
- Tenant-isolation was spot-checked (about 15 endpoints) rather than proven for all.
- Production configuration (flags, profile, TLS, nginx, CORS origin value) was not read; no SSH to the VM was made.
- The frontend and agent-service were consulted only where they clarify the API contract (`frontend/src/lib/api.ts`, `copilotStream.ts`, `vercel.json`).
- The 4 Docker-dependent tests were not run.

## 8. Discrepancies between `CLAUDE.md` and the source

- `CLAUDE.md` says rate-limit values are "read by no limiter" in its provisioned-but-unused list. A `RateLimitFilter` now exists and reads them (`RateLimitFilter.java`), gated off by default, so that bullet is stale.
- It also says `audit_logs` has no writer; `AuditService` (`AuditService.java`) writes login/register events when `security.audit.enabled` is on (default off).
- `CLAUDE.md` says "Anyone authenticated can hit any endpoint." That is true for most routes, but several hand-written `OWNER`/`ADMIN` checks do exist (section 2.11); because every registrant is `OWNER`, they are not effective.
- The documented test-count claims in `CLAUDE.md` (for example 2416 or 2375 in different phase sections) are older than the current suite (3295 executed).
