# Android Client — Security Readiness Audit

Scope: audit-only, passive repository reading. No files were modified, nothing was deployed or rotated, and no live host was contacted. No secret values were read into this report. The local `careerpilot.env` is git-ignored (`.gitignore:39`, confirmed with `git check-ignore`) and was not opened.

Line numbers are relative to the files as read on 2026-12-20. Paths are relative to the repo root.

---

## 0. Executive summary

The backend can serve an Android client over its existing REST/SSE API, but it is **not ready for a public mobile release**. A mobile app cannot be force-updated or hot-patched the way a web bundle can, and it keeps a login for a long time on a device the user has lost control of. That makes the gaps below more costly than they are on the web.

Ranked release blockers (details in §3):

1. **B1. Every self-registered user is an `OWNER`, and the "admin" checks accept `OWNER`.** Anyone who registers is effectively admin.
2. **B2. `/api/enterprise/**` and `/api/company-discovery/**` are `permitAll()` and include state-changing endpoints.**
3. **B3. No refresh token, no logout/revocation, no account deletion, no data export.** The access token lives 60 minutes with no server-side kill switch. Google Play requires in-app account deletion.
4. **B4. Rate limiting and brute-force protection are off by default and can be bypassed.** The filter is dark-shipped, and when enabled it trusts the client-controlled first `X-Forwarded-For` value.
5. **B5. The agent-service is proxied to the public internet by the repo's nginx config, and it has no authentication.**
6. **B6. No password reset, no email verification, no social login.** Account recovery does not exist, and that is a support and security problem for mobile users.

Several further high and medium items follow, including a likely cross-tenant overwrite through entity mass-assignment, and an IDOR on `GET /api/jobs/by-ids`.

---

## 1. VERIFIED FACTS

### 1.1 Authentication and token design

| Item | Finding | Evidence |
|---|---|---|
| Token type | A single stateless JWT access token, `Authorization: Bearer`. | `backend/src/main/java/ai/careerpilot/security/JwtService.java:58-68`, `security/JwtAuthFilter.java:133-138` |
| Signing | HMAC with a symmetric key from `JWT_SECRET`. `signWith(key)` with no explicit algorithm, so JJWT picks HS256, HS384 or HS512 from the key length. The secret must be at least 32 characters, enforced at boot. | `JwtService.java:35-40, 66` |
| Claims | `sub`=userId, `iss`="careerpilot", `iat`, `exp`, plus custom `org`, `email`, `role`. No `jti`, no `aud`, no token version. | `JwtService.java:60-65` |
| TTL | Access token is 60 minutes. `refresh-token-ttl-days: 30` is declared but nothing reads it. | `backend/src/main/resources/application.yml:656-660` |
| Refresh | **Does not exist.** `AuthController` exposes only `/register` and `/login`. `AuthResponse` has no refresh field. The `refresh_tokens` table exists in `V1__init.sql:152-160` but has no writer. CLAUDE.md is correct on this. | `api/AuthController.java:28-46`, `api/dto/AuthDtos.java` |
| Logout / revocation | **Does not exist.** There is no logout endpoint, no token denylist, no `jti` and no per-user token version. A stolen token is valid until it expires. | grep over `backend/src/main/java` found no logout, revoke or denylist code. |
| Per-request user check | `JwtAuthFilter` trusts the claims alone. It does not re-read the user, so a disabled or deleted user, or a changed role, keeps working until the token expires. `login()` does not check `User.status` either. | `JwtAuthFilter.java:139-149`, `service/AuthService.java:76-84` |
| Password hashing | BCrypt, cost 12. | `SecurityConfig.java:41-44` |
| Password policy | Length 8–100 only. | `api/dto/AuthDtos.java:15` |
| Password reset / forgot password | **Absent.** | grep over `backend/src/main/java` |
| Email verification | **Absent.** `emailVerified` is stored as `false` at registration and never read or changed. | `AuthService.java:69`, `domain/User.java:24` |
| OAuth / social login / Google Sign-In | **Absent.** | grep over `backend/src/main/java` |
| Account deletion / data export | **Absent.** There are no endpoints for a user to delete their account or export their data. | grep over `backend/src/main/java` |
| User enumeration | `POST /register` returns 409 "Email already registered". Login returns a uniform 401, but an unknown email skips the BCrypt comparison, so response time differs. | `AuthService.java:49-51, 77-81` |
| Auth audit | `AuditService` writes login and register events, but only when `security.audit.enabled=true` (default `false`). | `service/AuditService.java:30-52`, `application.yml:667-669` |

### 1.2 Authorization and tenant isolation

**V1. Every registered user becomes `OWNER`, and the admin gate accepts `OWNER`.**
- `AuthService.register` hard-codes `.role("OWNER")` (`AuthService.java:67`).
- The admin checks are `ADMIN_ROLES = Set.of("OWNER", "ADMIN")` in `AdminStatsController.java:34`, `AdminCandidateProfileController.java:29`, `AdminJobIntelligenceController.java:26`, `RetentionController.java:29` and `JobDiscoveryController.java:45`.
- Result: any account created through the public `/api/auth/register` passes every "admin-only" check. That includes retention purge (`POST /api/admin/retention/run`), profile backfills and the job-lake run.
- No `@PreAuthorize` is used anywhere, as CLAUDE.md states, although `@EnableMethodSecurity` is on (`SecurityConfig.java:22`).

**V2. Unauthenticated, state-changing endpoints.** `SecurityConfig.java:61-73` permits without authentication:
- `/api/enterprise/**`. `EnterpriseConnectorController` has `POST /{id}/enable`, `/{id}/disable`, `/{id}/sync`, `/sync-all` and `/sync-failed`, plus listing and statistics (`api/EnterpriseConnectorController.java:29-73`). None of them has any identity check, and `AuthenticatedUser` is not even a parameter.
- `/api/company-discovery/**`. `CompanyDiscoveryController` has `POST /{id}/approve`, `/{id}/reject` and `POST /run` (`api/CompanyDiscoveryController.java:28-47`). `/run` triggers outbound probing.
- `/api/diagnostics/**`, `/api/ai/health`, `/api/ai/stats`, `/actuator/health` and `/actuator/info`. These are read-only and intentionally public, but see V3.
- `/v3/api-docs/**` and `/swagger-ui/**` are permitted in the security chain, but `application-prod.yml` disables springdoc under the `prod` profile (`application-prod.yml:20-30`). Compose sets the prod profile per CLAUDE.md. **Not verified on the live host.**
- The source comments openly say this was a design choice ("no-auth … convention", `EnterpriseConnectorController.java:12-17`).

**V3. Diagnostics exposure.** `/api/diagnostics/**` includes `/ai` (provider order, key-loaded flags, per-provider stats), `/workflow`, `/browser` (Chromium runtime, ATS validation campaign aggregates) and `/observability`. Per CLAUDE.md these were deliberately left open for uptime monitoring. I did not read every response body. The ones I did read emit aggregates, not secrets. **Whether any diagnostics body leaks sensitive operational data is NOT fully verified.** `management.endpoints.web.exposure.include: health,info,metrics,prometheus` (`application.yml:116-117`) shows that `/actuator/metrics` and `/actuator/prometheus` are exposed, but they fall under `anyRequest().authenticated()` and are not in the permit list.

**V4. IDOR and tenant-isolation findings.** Isolation is done by hand per service, as documented. Most `findById` call sites include an ownership check (`ApplicationService.java:29-85`, `ResumeService.java:60-64`, `ResumeVersionService.java:110-115`, `ResumeIntelligenceCenterService.java:95-140`, `ConversationMemory.java:41-100`, `WorkflowService.java:83-86`). Exceptions:
- **`GET /api/jobs/by-ids`** returns `jobs.findAllById(ids)` with no org or user filter (`api/JobController.java:91-100`, `service/JobService.java:206-232`). The javadoc claims callers restrict the ids to jobs the user has an Application for, but the endpoint does not do that. It takes any comma-separated UUIDs from the query string, so any authenticated user can read any org's private job by UUID. UUIDs are unguessable, which limits exploitability, but the claim in the comment is false.
- **Workflow job selection.** `WorkflowService.buildSelectedJobs` calls `jobs.findById(id)` with no org check (`service/WorkflowService.java:115-123`). By contrast `buildOptimizationJobs` does have the check (line 133). A foreign org's job description can be pulled into the user's workflow output.
- **`ApplicationService.reassignResume`** sets `resumeId` to any UUID without checking that the resume belongs to the caller (`ApplicationService.java:66-72`). `create` does not validate `jobId` or `resumeId` either.
- **Entity mass-assignment.** `POST /api/applications` binds a raw `Application` entity (`api/ApplicationController.java:39-42`). `POST /api/jobs` binds a raw `Job` entity (`api/JobController.java:75-78`). Both entities declare `@Id @GeneratedValue` with no `@Version` (`domain/Job.java:15-16`, `domain/Application.java:15-16`). The service overwrites `userId`/`orgId` but not `id`. If a client supplies an existing `id`, Spring Data's `save` treats it as not-new and merges. That could overwrite an existing row and re-home it to the caller's org. **This is plausible from the code but NOT verified by a runtime test.** The impact would be highest for discovered-pool jobs (`org_id IS NULL`), which are visible to everyone and so have discoverable ids.
- **Responses return raw JPA entities** (`ResponseEntity<Resume>`, `List<Resume>`, `List<Application>`, `Job`). `Resume` carries `s3Key`, `parsedText` (the full resume text), `candidateProfileJson` and `extractedSkillsJson` (`domain/Resume.java:20-35`). Every list call therefore ships the full parsed resume text and the internal storage key. That is a payload-size problem on mobile and an internal-detail leak.

**V5. Error handling.** `GlobalExceptionHandler.generic` returns `e.getMessage()` for any unhandled exception with a 500 (`api/GlobalExceptionHandler.java:95-105`). `SecurityException` is returned as 403 with its message. `server.error.include-message: always` is set (`application.yml:87-88`). Exception text from the JDBC, AWS SDK and WebClient layers can reach the client.

### 1.3 Rate limiting and brute-force protection

- `RateLimitFilter` exists and is registered ahead of the JWT filter (`SecurityConfig.java:77`), with a limit of 10 per minute on `/api/auth/*` and 120 per minute elsewhere. It is gated `security.rate-limit.enabled`, **default `false`** (`security/RateLimitFilter.java:205-211`, `application.yml:661-666`).
- `SECURITY_RATE_LIMIT_ENABLED` appears in none of `docker-compose.yml`, `docker-compose.local.yml`, `careerpilot.env.example` or the deployment scripts. So unless it was added by hand to the VM's env file (**NOT VERIFIED; the file is git-ignored**), **login and register have no throttling in production**.
- Even when enabled, the key is the first value of the client-supplied `X-Forwarded-For` (`RateLimitFilter.java:254-260`). The repo's nginx config uses `$proxy_add_x_forwarded_for`, which appends to whatever the client sent (`deployment/nginx/careerpilot.conf`, `/api/` block). An attacker who sends a varying `X-Forwarded-For` header gets a fresh bucket on each request. The key is also not per-account, so there is no lockout per username. The same IP logic feeds `AuditService.clientIp` (`AuditService.java:68-73`), so audit IPs are spoofable.
- The limiter is in-memory and per-process, which is acceptable for the single-VM deployment but not for scale-out.
- Mobile carriers use CGNAT, so many users share one IP. A per-IP limit of 10 auth requests per minute would be hit by legitimate users. The limiter would need to move to per-account plus per-device keys before it is relied on.

### 1.4 CORS

`SecurityConfig.corsSource` uses exact origins from `CORS_ALLOWED_ORIGINS` (default `http://localhost:5173`), allows `GET/POST/PUT/PATCH/DELETE/OPTIONS`, headers `Authorization/Content-Type/Accept`, and `allowCredentials(true)` (`SecurityConfig.java:81-96`). There are no wildcards. That is sound for the web client. CORS does not apply to native Android HTTP clients (OkHttp/Retrofit), so it neither blocks nor protects them. It only matters if the Android app uses a WebView/Capacitor shell, whose origin (for example `https://localhost` or `capacitor://localhost`) would have to be added. Keep that list minimal. CSRF is disabled (`SecurityConfig.java:49`), which is correct for a bearer-token API with no cookies.

### 1.5 File access and storage

- Uploads go through `ResumeService.upload`, which stores under `resumes/{userId}/{uuid}-{originalFilename}` (`storage/S3StorageService.java:40-50`). The original filename is embedded in the object key unsanitised. In S3 or MinIO this is a key, not a filesystem path, so path traversal is not the risk. Odd characters and very long names are.
- There is no content-type or extension allow-list and no magic-byte check. The client-supplied `Content-Type` is stored. The only limits are 10 MB per file and 12 MB per request (`application.yml:83-85`). The file is parsed with Apache Tika, so a hostile document is an attack surface for the parser.
- Downloads are streamed through the backend with an ownership check, not via presigned URLs (`ResumeController.java:56-71`, `ResumeVersionService.java:110-115`). I found **no presigned-URL generation** in the code, which is good for mobile: nothing is handed out that can leak. The original uploaded resume is not downloadable through the API; only optimized versions are.
- MinIO is not published on any host port in the base compose file (`docker-compose.yml:61-67`). The bucket is created with default settings by `ensureBucket()` and no bucket policy is set in code, so it is private by default. **The live bucket policy is NOT VERIFIED.**
- The Android app should not use S3 credentials of its own. The current design, where it only talks to the backend, is the right one.

### 1.6 Transport, nginx and TLS

- The repo's nginx file is **HTTP-only** (`listen 80;`). The comment says the HTTPS block is "certbot-managed on the VM, not checked into this repo" (`deployment/nginx/careerpilot.conf`, headers section). So **TLS configuration, HSTS and cipher policy are NOT VERIFIED from the repo.**
- HSTS is explicitly absent from the repo's config. The note says to add `Strict-Transport-Security "max-age=31536000; includeSubDomains"` once HTTPS exists.
- The CSP allows `'unsafe-inline'` for scripts and styles (accepted in a comment because of Swagger). `X-XSS-Protection` is set, which is obsolete but harmless.
- `location /agent/` proxies `127.0.0.1:8088/` to the public internet (`deployment/nginx/careerpilot.conf`, "Agent service" block). The agent-service has no authentication: its routes `/health`, `/metrics`, `/runs`, `/runs/resume`, `/runs/{thread_id}`, `/workflows/{id}/runs` and `/skill-gap/runs` carry no auth dependency (`agent-service/app/main.py:219-458`, `app/dispatcher/router.py`, `app/skillgap/router.py:71`). The comment calls this "diagnostics only", but the proxy does not restrict it to health paths. **If the VM runs this config as committed, anyone on the internet can start LLM workflows (cost and quota abuse) and read run state by `thread_id`.** **Whether the live nginx matches the repo is NOT VERIFIED.** Compose binds the agent to `127.0.0.1:8088` (`docker-compose.yml:104-105`), so only the nginx route can expose it.
- Backend behind nginx: `server.forward-headers-strategy: framework` (`application.yml:105`) lets Spring trust forwarded headers from any caller that can reach port 8080. Compose binds 8080 to loopback (`docker-compose.yml:158-159`), so only nginx reaches it.
- Redis and MinIO have no published ports in the base compose file (`docker-compose.yml:41, 61-67`).

### 1.7 Secrets handling

- `.gitignore` ignores `.env`, `.env.*` and `careerpilot.env` (`.gitignore:38-39`). `git ls-files` shows only `careerpilot.env.example` tracked, and the history shows a commit "Add env files to gitignore" (`e044943e`).
- **Not verified:** whether a real secret was ever committed in `b476d9f3` before the ignore rule. The log query only listed the two commits touching the paths. A full history secret scan was not run. Run `gitleaks` or `trufflehog` over the whole history before release.
- Secret-like values are read from the environment (`JWT_SECRET`, `DATABASE_URL`, `MINIO_*`, provider API keys). I saw no secret in the checked-in YAML, but I did not exhaustively scan every file for secret-like literals.
- Local artifacts at the repo root (`backend-boot.log`, `docker-up.log`) are git-ignored via `*.log`. I did not open them. They could contain startup output, including the JWT fingerprint line that `JwtService` logs (`JwtService.java:44-45`: the first 8 hex chars of a SHA-256 of the secret; it is not reversible but is operational metadata).

### 1.8 SSRF

- `POST /api/execution/validate-page` accepts a caller-supplied URL and drives a headless browser. It is authenticated and protected by `ValidationUrlPolicy` (host allow-list plus resolved-address check) and a feature flag that defaults to off (`execution/api/ExecutionController.java:60-77`, per CLAUDE.md's description). The design reads as sound. **I did not review `ValidationUrlPolicy` line by line.** DNS rebinding between the check and the navigation is a theoretical residual risk to test.
- I found no other endpoint that takes a URL parameter and fetches it (`grep` for `url`/`uri` request params in `api/`). The GitHub MCP tool takes a `username`, not a URL, and is behind `mcp.github.enabled` (default off).
- Outbound calls to job boards use fixed provider endpoints.

### 1.9 Logging and PII

- The log statements I sampled do not log passwords or tokens. `JwtAuthFilter` logs only the exception class at debug (`JwtAuthFilter.java:154`). Login failures write the attempted email into `audit_logs` when auditing is on (`AuthController.java:42`), which is expected for audit but is PII.
- Production log level is WARN root and INFO for `ai.careerpilot` (`application-prod.yml`). Nginx access logs will contain full URLs and client IPs. No tokens are in URLs, because the API uses a header.
- A systematic review of every `log.*` call across ~30 packages was **not performed**. Treat the PII-in-logs result as "no issue found in a sample".

### 1.10 Web-client token storage (relevant to Android parity)

The web app persists auth state in `localStorage` through zustand `persist` under the key `careerpilot-auth` (`frontend/src/lib/auth.ts:28-39`). That is acceptable for the web but must **not** be copied to Android.

---

## 2. ASSUMPTIONS

- The production host runs the nginx config as committed, the `prod` Spring profile, and the committed compose file. I could not confirm any of this without touching the host.
- `SECURITY_RATE_LIMIT_ENABLED` and `SECURITY_AUDIT_ENABLED` are unset on the VM, because no deployment file sets them.
- The Android app will be a native Kotlin client. A Capacitor or WebView shell is treated as an alternative in §4.
- The app will be published on Google Play, so Play's User Data policy (in-app account deletion, a Data safety form, a privacy policy URL) applies.
- UUID v4 ids are unguessable in practice, which lowers the exploitability of the ID-based findings.

---

## 3. FINDINGS, RANKED

### Critical: release blockers

**B1. Role model makes every user an admin.** `AuthService.java:67` plus the `ADMIN_ROLES` sets listed in §1.2 V1.
- Impact: any user can trigger admin operations, including the retention purge, which deletes data.
- Fix: register new users as `USER` (the entity comment already lists `USER | ADMIN | OWNER`, `domain/User.java:22`), restrict `OWNER`/`ADMIN` to a deliberate bootstrap path, and enforce with `@PreAuthorize("hasRole('ADMIN')")` on admin controllers. Review existing production rows, because current users all hold `OWNER`.

**B2. Unauthenticated mutating endpoints.** `SecurityConfig.java:61-73`, `EnterpriseConnectorController`, `CompanyDiscoveryController`.
- Impact: anyone on the internet can enable, disable and sync connectors, approve or reject discovered connectors, and trigger outbound probing runs.
- Fix: remove `/api/enterprise/**` and `/api/company-discovery/**` from `permitAll`, require an admin role, and have each controller take `AuthenticatedUser`.

**B3. No refresh, logout, revocation, account deletion or data export.**
- Impact on mobile: either the app asks the user to log in again every hour, which is poor UX, or the team lengthens the access TTL, which makes a stolen device token valid for a long time with no way to cut it off. Google Play requires users to be able to delete their account from inside the app and from a web resource, and Play rejects submissions without it. There is also no way to honour a data-export request under GDPR-style regimes.
- Fix (minimum viable):
  1. Add `POST /api/auth/refresh`, `POST /api/auth/logout` and `POST /api/auth/logout-all`.
  2. Store refresh tokens hashed (SHA-256 of a 256-bit random value) in the existing `refresh_tokens` table. Bind them to a device id, rotate on every use, and revoke the whole family if an old token is replayed.
  3. Keep the access token short (10–15 minutes).
  4. Add `DELETE /api/users/me` (hard delete or scheduled delete, covering `resumes`, S3 objects, applications, profile, conversations, memory and so on) and `GET /api/users/me/export`.
  5. Add a server-side check that the user is still active, or a token-version claim, so a deleted or disabled user is cut off at once.

**B4. Brute-force protection is absent in practice.** §1.3.
- Impact: unlimited credential-stuffing against `/api/auth/login`. Registration spam is unlimited too.
- Fix: enable the limiter in production, key it from nginx's `$remote_addr` rather than the first `X-Forwarded-For` value (set `proxy_set_header X-Forwarded-For $remote_addr;` so a client cannot prepend), add a per-account failure counter with exponential backoff, and consider CAPTCHA or device attestation (Play Integrity) on register.

**B5. Agent-service reachable publicly with no authentication.** §1.6. **Confirm on the VM first.**
- Fix: delete the `/agent/` location, or limit it to `/agent/health`. Add a shared-secret header or mTLS between backend and agent-service so a loopback or internal-network caller is not implicitly trusted.

**B6. No password reset or email verification.**
- Impact: a mobile user who forgets a password is locked out permanently. Accounts can be created with any unverified email address, which also allows pre-registering someone else's email.
- Fix: add email verification and a time-limited, single-use reset token flow. Consider Google Sign-In via Credential Manager as the easier mobile path, with server-side ID-token verification.

### High

- **H1. Probable cross-tenant overwrite through entity mass-assignment** (`POST /api/jobs`, `POST /api/applications`, §1.2 V4). Add request DTOs and never bind JPA entities. Add a regression test that posts an existing id.
- **H2. `GET /api/jobs/by-ids` has no ownership filter** (`JobController.java:91-100`, `JobService.java:206-232`). Restrict the ids to the caller's Applications and discovered-pool jobs (`org_id IS NULL`) or their own org.
- **H3. Raw entities in responses** (`Resume.parsedText`, `s3Key`). Add response DTOs. This also matters for mobile payload size.
- **H4. Stateless 60-minute token with no revocation and no live user check** (§1.1). Covered by B3, but a role change or user disable should take effect immediately.
- **H5. HTTPS, HSTS and TLS policy unverifiable from the repo** (§1.6). Capture and commit the live nginx server block and verify it with an external scan. Android 9+ blocks cleartext by default, so the app will fail closed, but the server should still redirect 80→443 and send HSTS.
- **H6. Full git history has not been scanned for secrets** (§1.7).
- **H7. Upload validation.** Add a content-type and magic-byte allow-list (PDF/DOCX/TXT), sanitise the filename in the object key, and confirm Tika runs with resource limits.

### Medium

- **M1. Public diagnostics surface** (`/api/diagnostics/**`, `/api/ai/*`). Fine for health, but review each body for provider order, key-presence flags and queue internals. Put the detailed ones behind auth, and keep a minimal `/actuator/health`.
- **M2. Error messages leak internals** (`GlobalExceptionHandler.generic`, `include-message: always`). Return a generic message plus a correlation id on 5xx.
- **M3. Registration enumerates emails** (409). Pair the fix with email verification, so the response can be neutral.
- **M4. Login timing difference** for unknown versus known email. Run a dummy BCrypt comparison for unknown users.
- **M5. Password policy** is length-only. Add a breached-password check (HIBP k-anonymity) and raise the minimum to 10–12.
- **M6. `ApplicationService.reassignResume`/`create`** accept foreign ids (§1.2 V4). Validate ownership of `resumeId` and `jobId`.
- **M7. `buildSelectedJobs` has no org check** (`WorkflowService.java:115-123`).
- **M8. Audit is off by default.** Turn it on, and also record password change, deletion and token-refresh events once they exist. Log the real client IP, not the spoofable header.
- **M9. CSP `'unsafe-inline'`** in nginx. Low impact for an API host, but worth fixing for the Swagger-less production build.
- **M10. `ADMIN_ROLES` is duplicated in five controllers.** Centralise it so the fix for B1 cannot be applied to only some of them.

### Low

- **L1.** The JWT secret fingerprint is logged at startup (`JwtService.java:44-45`). It is non-reversible, but drop it from production logs.
- **L2.** No `aud` claim, so a token cannot be scoped to the mobile client. Add `aud` and a `client` claim when you add refresh.
- **L3.** `X-XSS-Protection` header is obsolete.
- **L4.** The upload filename in the object key may contain characters that complicate later S3 tooling.
- **L5.** SSE streaming for the Copilot has a 180 s server timeout. Mobile networks will need reconnect handling, which is a client concern, not a security one.

---

## 4. ANDROID-SPECIFIC RECOMMENDATIONS

These are design recommendations. Nothing here was verified against an Android codebase, because none exists in this repo.

**Token storage.**
- Keep the refresh token in encrypted storage backed by the Android Keystore. Use a Keystore AES-GCM key, non-exportable, with `setUserAuthenticationRequired` if biometrics are wanted, and store the ciphertext in DataStore or a private file. `EncryptedSharedPreferences` (Jetpack Security Crypto) is deprecated, so prefer Tink with an `AndroidKeysetManager` and a Keystore master key, or your own Keystore wrapper over DataStore.
- Keep the access token in memory only and refresh it on demand.
- Never put a token in logs, crash reports, analytics events, deep-link URLs or `Intent` extras.

**Refresh flow.**
- Use an OkHttp `Authenticator` (not an interceptor that retries blindly) that single-flights the refresh with a mutex, so parallel 401s trigger one call.
- Rotating refresh tokens (§3 B3) means the client must persist the new token atomically before using it. On a reuse-detected response, wipe local state and send the user to login.
- Send a stable per-install device id (random UUID in Keystore-backed storage, not an IMEI or ad-id) so the server can list and revoke devices.

**Certificate pinning.**
- The backend uses a Let's Encrypt certificate (per CLAUDE.md, the domain is `careerpilot-ai.duckdns.org`; **not verified live**). Let's Encrypt certificates rotate about every 60–90 days, and the intermediates have changed (R3 to R10/R11/E5/E6 and so on).
- Pinning the leaf certificate would break the app at each renewal. Pinning an intermediate is fragile too.
- If you pin at all, pin the **SPKI of the account key you control** by reusing the key on renewal (`certbot --reuse-key`), plus at least one backup pin, and ship pin updates with a kill switch (remote config) so a bad pin cannot brick the app.
- The pragmatic recommendation is **not to pin for v1**. Rely on the system trust store with a `network_security_config.xml` that disallows user-installed CAs in release builds, and revisit pinning after a certificate-management process exists. A DuckDNS domain also limits how much pinning is worth.

**Network security config.**
- Release builds: `cleartextTrafficPermitted="false"` for the base config, with no debug overrides compiled in. Only a `<debug-overrides>` block may trust user CAs for local development.
- Set `android:usesCleartextTraffic="false"` in the manifest. Enable the app's Gradle `buildConfigField` for the base URL per build type, so a release build cannot point at `http://10.0.2.2`.

**Deep links and App Links.**
- Use verified Android App Links (`https` scheme, `autoVerify`) with `/.well-known/assetlinks.json` served from the production domain. The repo has no such file and `frontend/public` does not exist, so there is no current place for it. The file would need to be served by nginx or Vercel at the host that the links use. Note that the API host (DuckDNS) and the web host (Vercel) are different origins, and the file must live on the host in the link.
- Do not carry tokens or one-time secrets in link parameters. Validate every link parameter as untrusted input. Reset and verify-email links (once added) should carry a single-use opaque code and be exchanged over POST.
- Avoid custom URI schemes for anything that carries an authorisation outcome. They can be hijacked by another installed app.

**Biometrics.**
- Use `BiometricPrompt` with a Keystore key bound to authentication (`setUserAuthenticationRequired(true)`, `setInvalidatedByBiometricEnrollment(true)`) as a local gate for unlocking the stored refresh token. It is a convenience layer on top of server-side session control, not a replacement for it.
- Never treat a bare "biometric succeeded" boolean as proof of identity. Use the CryptoObject.

**Backups and data at rest.**
- Set `android:allowBackup="false"`, or use `dataExtractionRules` and `fullBackupContent` to exclude token stores and the cache. Cached resume text and Copilot history are sensitive PII. Exclude them or encrypt them.
- Clear caches and the keystore entries on logout and on account deletion.

**WebView / Capacitor (if chosen).**
- A Capacitor shell would reuse the web app's `localStorage` token store, which is the weakest of the options, and it needs a CORS entry for its origin. Prefer native Kotlin or Compose for a release that handles resumes and job-application PII.
- If a WebView is used anywhere: disable `setJavaScriptEnabled` unless required, set `allowFileAccess=false`, `allowContentAccess=false`, never use `addJavascriptInterface` with untrusted content, restrict navigation to an allow-list of hosts, and disable remote debugging in release.

**Other client controls.**
- Enable R8 minification, strip logs in release, and set `FLAG_SECURE` on screens that show resume text if you want to block screenshots and the recents preview.
- Use Play Integrity attestation on register and login to raise the cost of automated abuse, since the backend has no CAPTCHA.
- Streaming Copilot over SSE needs an OkHttp client with a long read timeout and explicit handling of a mid-stream disconnect.
- Expect large payloads on list endpoints until the response DTOs in H3 exist, and paginate.

**Play policy checklist.** Account deletion in-app and via a web URL, a Data safety form that covers resume content and any third-party AI processors (the backend sends resume text to external LLM providers, so disclose that), a privacy policy, and a target-API-level check.

---

## 5. NOT VERIFIED

- Live nginx configuration, HTTPS server block, HSTS, cipher policy and certificate chain.
- Whether `SECURITY_RATE_LIMIT_ENABLED` and `SECURITY_AUDIT_ENABLED` are set on the VM, and whether the prod profile is active there.
- Whether the live host exposes `/agent/`.
- Live MinIO bucket policy.
- Runtime behaviour of the mass-assignment overwrite (§1.2 V4). The path is read, not executed.
- Full git-history secret scan.
- Line-by-line review of `ValidationUrlPolicy`, of every diagnostics response body, and of every `log.*` call.
- The remaining controllers beyond the sampled set (the Mission, Strategy, Skill-gap, Workflow-registry, Candidate-profile, Country and International controllers). They follow the documented `userId` pattern, but I did not audit each.
- The `frontend/` build for secrets or hard-coded URLs.
- Whether existing production users all have role `OWNER`. That is inferred from the registration code.

---

## 6. SUGGESTED ORDER OF WORK

1. B1 and B2 first. They are small code changes with the largest risk reduction, and they do not depend on any mobile work.
2. Confirm B5 and H5 on the VM, and fix nginx (drop `/agent/`, set `X-Forwarded-For` from `$remote_addr`, add the 80→443 redirect and HSTS).
3. B4: enable and correct the rate limiter, then add per-account throttling.
4. B3: refresh, logout, revocation, deletion and export. This is the largest piece and the one the mobile design depends on. Lock the API contract before building the Android client.
5. B6: reset and verification flow, and optionally Google Sign-In.
6. H1–H3, H6, H7, then the medium items.
7. In parallel, design the Android storage, refresh and network-security-config as in §4.
