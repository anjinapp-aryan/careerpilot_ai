# Android Infrastructure Readiness Audit

Scope: can the existing CareerPilot AI infrastructure serve the web app and a native Android app at the same time?
Method: static source review only. No file was modified, nothing was deployed, no SSH or OCI access was used.
Date of audit: 2026-12-20. Repo state: branch `main`, clean working tree at session start.

## 0. Live-server access: what was and was not done

I made three passive, unauthenticated HTTPS GET requests with `curl` (15 s timeout each) from the audit machine:

- `https://careerpilot-ai.duckdns.org/actuator/health`
- `https://careerpilot-ai.duckdns.org/.well-known/assetlinks.json`
- `https://careerpilot-ai.duckdns.org/privacy`

All three failed to return any HTTP response (the first timed out with curl exit 28; the other two reported status `000`). I did not retry or probe further. **Every statement about live behaviour (TLS version, HTTP/2, certificate, real nginx config on the VM, current load, whether the site is even up) is therefore NOT VERIFIED.** All findings below come from files in the repository.

---

## 1. VERIFIED FACTS (from source)

### 1.1 Topology and what is public

- Production compose publishes `backend`, `agent-service` and `frontend` on loopback only (`docker-compose.yml:105`, `:159`, `:185`). `redis` and `minio` publish nothing (`docker-compose.yml:35-69`). Only host nginx is meant to face the internet (`DEPLOYMENT_ORACLE_CLOUD.md:209-217`).
- Postgres is external (Neon), not in compose (`docker-compose.yml:1-4`).
- **The nginx file in the repo is HTTP-only** (`deployment/nginx/careerpilot.conf:27-30`, `listen 80`). TLS, HTTP/2 and HSTS are described as "certbot-managed on the VM, not checked into this repo" (`careerpilot.conf:58-59`). `DEPLOYMENT_ORACLE_CLOUD.md:234-238` states that nginx install and TLS setup are "not yet documented". So the actual public TLS configuration is not reproducible from the repo.
- The nginx `location /` proxies to the frontend container on 5173 (`careerpilot.conf:101-102`), while the header comment at line 54 says it "currently proxies to Vercel instead". These disagree; `DEPLOYMENT_ORACLE_CLOUD.md:6` and `CLAUDE.md` say the frontend is on Vercel. Which is true on the VM is NOT VERIFIED. It does not affect Android (the app talks to `/api/`).

### 1.2 Tenancy and schema

- `organizations` and `users` (with `org_id NOT NULL`, `email UNIQUE`, `role`, `status`) are in `V1__init.sql:5-25`. `resumes` carries both `user_id` and `org_id` (`V1__init.sql:~58-72`). `subscriptions` and `usage_records` are org-scoped (`V1__init.sql:~28-52`).
- Tenancy is a plain column plus manual `userId.equals(...)` checks in services (as CLAUDE.md says). There is no row-level security. Nothing in the schema is web-specific, so an Android client sees the same tenant model with no schema change.
- There is no table or column for device tokens, push registration, app version or platform. Repository grep for `fcm|firebase|device_token|min-version|forceUpdate|assetlinks|privacy` in backend sources, yml, sql and docs found nothing relevant (the only frontend hit is `Register.tsx`, not reviewed in detail).
- 94 Flyway migrations (V1 to V94) exist. Hibernate is `validate` (`application.yml:68`), so any Android-driven table (device tokens) needs a new `V95+` migration.

### 1.3 Authentication and sessions (matters most for a mobile client)

- Access token TTL is 60 minutes; `refresh-token-ttl-days: 30` is configured (`application.yml:657-660`), but `AuthController` maps only `/register` and `/login` (`AuthController.java:17,28,35`). **There is no refresh endpoint.** CLAUDE.md also lists `refresh_tokens` as provisioned but unused. A mobile app would force re-login every hour, or must store the password, which is unacceptable.
- `JwtAuthFilter` reads only `Authorization: Bearer` (`JwtAuthFilter.java:36-37`). A good fit for native HTTP clients; no cookie or CSRF dependency (CSRF disabled, `SecurityConfig.java:49`).
- Public (no-auth) paths include `/api/auth/**`, `/api/diagnostics/**`, `/actuator/health`, `/actuator/info`, `/v3/api-docs/**`, `/swagger-ui/**` (`SecurityConfig.java:61-73`). `/actuator/prometheus` and `/actuator/metrics` are exposed (`application.yml:114-117`) but not on the permit list, so they require auth.
- No `@PreAuthorize` usage (CLAUDE.md); not independently re-verified across all controllers.

### 1.4 CORS / Origin

- Exact-origin allow-list from `CORS_ALLOWED_ORIGINS`, default `http://localhost:5173`; the env example value is the placeholder `https://your-app.vercel.app` (`SecurityConfig.java:82-95`, `application.yml:672-673`, `careerpilot.env.example:206`). Allowed headers are only `Authorization, Content-Type, Accept` (`SecurityConfig.java:91`).
- A native Android HTTP client (OkHttp/Retrofit) sends no `Origin` header, so CORS does not apply to it. It matters only if a WebView/Capacitor/TWA shell is used (origins such as `https://localhost` or `capacitor://localhost`), in which case the list must be extended, and any custom header such as `X-App-Version` would be rejected by the allowed-headers list.

### 1.5 Resume storage (MinIO) and file transfer

- Storage is the AWS SDK `S3Client` pointed at `MINIO_ENDPOINT`, path-style (`S3Config.java:128-144`, `application.yml:675-681`). The documented endpoint is the internal `http://minio:9000` (`careerpilot.env.example:126`).
- **There are no presigned URLs anywhere.** Grep for `presign` in backend sources returned nothing. Uploads and downloads are proxied through the backend: `POST /api/resumes` takes `MultipartFile` and calls `S3StorageService.upload`, which does `file.getBytes()` into memory (`ResumeController.java:39-43`, `S3StorageService.java:40-50`). Downloads return `byte[]` from the backend (`ResumeController.java:59-70`, `S3StorageService.java:66-68`).
- Consequence: MinIO needs no external reachability for Android, which is the safer outcome (MinIO is correctly not exposed). Android uses plain multipart upload and authenticated `GET` for download.
- Only optimised **resume versions** are downloadable (`/{id}/versions/{versionId}/download`, DOCX/TXT). I found no endpoint that downloads the originally uploaded file by id.
- Upload size limits: Spring multipart 10 MB file / 12 MB request (`application.yml:82-85`); nginx `client_max_body_size 20m` (`careerpilot.conf:33`). Limits are consistent (Spring is the tighter one).
- `ResumeService.upload` performs no content-type or extension validation; it stores whatever is sent and parses with Tika, swallowing parse errors (`ResumeService.java:34-50`). The S3 key embeds the client-supplied filename (`S3StorageService.java:41`). The `Resume` entity is returned directly from the controller (`ResumeController.java:40`), exposing `s3Key`. Neither is Android-specific, but a new client increases the chance of odd filenames or MIME types (Android often sends `application/octet-stream`).
- Bucket creation is lazy at startup, errors swallowed (`S3StorageService.java:29-38`).

### 1.6 SSE / streaming (Copilot)

- `POST /api/copilot/stream` returns `SseEmitter` with a 180 s timeout (`CopilotController.java:34-47`). Events: `meta`, `delta`, `done`, `error`. **No heartbeat/keep-alive comment is sent**, so a long provider cold start (CLAUDE.md quotes ~74 s for one provider) produces a silent connection.
- nginx `/api/` has `proxy_buffering off`, `proxy_cache off`, `proxy_http_version 1.1`, and 180 s send/read timeouts (`careerpilot.conf:65-83`), which matches the SSE cap. gzip excludes `text/event-stream` (`careerpilot.conf:42-43`). The `/api/` location does not set `Connection ""`, which is acceptable for HTTP/1.1 upstream keep-alive behaviour here.
- The endpoint is POST with a JSON body, so a native client needs a streaming HTTP client (OkHttp + manual SSE parsing); the browser `EventSource` is not usable for POST anyway (the web app already uses `fetch`, per the controller javadoc).
- Tomcat limits: 20 threads, 100 max connections, accept-count 20 (`application.yml:106-111`). `SseEmitter` releases the request thread, but the Reactor/AI side and the 20-thread pool are shared with every other request.

### 1.7 Redis

- `StringRedisTemplate` is used by five cache classes (`MatchCache`, `ResumeTailoringCache`, `ApplicationPackageCache`, `CoverLetterCache`, `GapAnalysisCache`). Defaults: `jobs.matching.cache-enabled=false`, `resume.tailoring.cache-enabled=false`, but `application.package.cache-enabled=true`, `cover.letter.cache-enabled=true`, `gap.analysis.cache-enabled=true` (inline `@Value` defaults). Whether those three caches do anything unless the corresponding pipeline stage is enabled was not traced.
- Rate limiting is **in-memory per IP**, not Redis (`RateLimitFilter.java:19-33`), disabled by default (`application.yml:661-666`). Keyed on first `X-Forwarded-For` hop (`RateLimitFilter.java:96-102`).
- Redis has `mem_limit: 128m` and no stated `maxmemory`/eviction policy or persistence config (`docker-compose.yml:35-46`). Not Android-relevant, but Redis is not a session store, so no sticky-session or token concern for mobile.

### 1.8 Health, monitoring, logging

- Compose healthchecks: backend `wget /actuator/health` (`docker-compose.yml:166-171`), agent-service `/health`, redis ping, minio `mc ready`. `restart: unless-stopped` everywhere.
- Prod profile sets `show-details: never` and WARN-level root logging (`application-prod.yml:5-17`). Swagger/api-docs disabled in prod (`application-prod.yml:19-27`). `application.yml:1520-1523` sets DEBUG for `ai.careerpilot` in the default profile; `SPRING_PROFILES_ACTIVE=prod` is in the env example (`careerpilot.env.example:843`).
- No external uptime monitor, alerting, log shipping, metrics scraper or crash-reporting config exists in the repo. Prometheus endpoint is exposed but nothing scrapes it. `deployment/verify.sh` is a manual script.
- No logging driver or rotation (`max-size`) is configured in compose (grep for `logging|log-driver|max-size` in `docker-compose.yml` returned nothing), so Docker's default json-file logs are unbounded on the VM disk.
- `RateLimitFilter` and an `AuditService` exist but both are dark by default (`application.yml:661-670`). There is no per-client/app-version telemetry.

### 1.9 Backups and recovery

- `deployment/backup.sh` backs up **config only** (env file, systemd unit, compose file), keeps 10, and explicitly excludes DB, MinIO data and volumes (`backup.sh:1-16`, `:67-86`). It is manual (no cron/timer found in `deployment/`).
- Database durability relies on Neon point-in-time recovery (`deployment/README.md:137`); retention plan/tier is not in the repo.
- **MinIO data lives in a single Docker volume `miniodata` on the VM** (`docker-compose.yml:68-69,187-188`), with no replication or backup in the repo (the README mentions "MinIO bucket replication" as a recovery path but nothing implements it). Resumes are user data; losing the VM disk loses them while Neon rows still reference the keys. This risk exists for web today; Android uploads add to it.

### 1.10 Capacity and resource limits

- VM facts (from CLAUDE.md, measured 2026-08-03, not re-verified): 1 vCPU, aarch64, 5.5 GiB RAM, 4 GiB swap. Compose ceilings: backend 2048m, agent 512m, minio 256m, redis 128m, frontend 64m (`docker-compose.yml:38,51,84,123,179`). Backend JVM `-Xmx768m`, SerialGC (`backend/Dockerfile:127`).
- Hikari pool max 10 against Neon (`application.yml:55`), Tomcat 20 threads. Heavy work (Chromium automation, LLM workflows, scheduled discovery) shares the one core.
- Bandwidth is not limited in the repo; the OCI egress allowance is NOT VERIFIED.

### 1.11 Things that do not exist in the repo

No `/.well-known/assetlinks.json`, no privacy-policy page or route, no app-version / force-update endpoint or config, no push (FCM) integration, no device-token table, no refresh-token endpoint, no API versioning header/prefix beyond `/api`, no CDN. Greps above found no matches; `frontend/` has no `public/` directory and `vercel.json` has only an SPA rewrite and cache/security headers (`frontend/vercel.json`).

---

## 2. ASSUMPTIONS (not verified, stated so they can be checked)

1. The VM runs a certbot-managed 443 server block equivalent to the repo's `/api/` block (same timeouts, buffering, body size). If it was hand-edited, the numbers in 1.5/1.6 may differ.
2. HTTP/2 is probably enabled by certbot's default `listen 443 ssl` only if `http2` was added; not known. It is not required for Android.
3. `careerpilot-ai.duckdns.org` serves a valid public certificate. Android 7+ rejects an invalid or expired cert outright (no browser click-through), and a DuckDNS name works but offers no SLA.
4. The native app will be a Kotlin/OkHttp client, not a WebView wrapper. If a WebView/TWA is chosen, section 1.4 and `assetlinks.json` hosting become mandatory work.
5. Early Android usage is small (tens to low hundreds of users). Cost and capacity numbers below use that.
6. The Neon plan, OCI egress quota and MinIO disk size are unknown.

---

## 3. Assessment against the questions asked

| Question | Verdict |
|---|---|
| Can existing infra serve web + Android simultaneously? | **Yes for the API path at low scale**, with blockers in auth (no refresh) and a few gaps below. The API is stateless bearer-JWT, with no cookies or sessions, so one backend serves both clients. |
| DB schema / tenancy | Ready. No change needed except future device-token table. |
| Redis | Not a dependency for mobile. No change. |
| MinIO / resume storage | Works by proxying through the backend. No external MinIO exposure needed. Consider presigned URLs only if file volume grows (it would require exposing MinIO or switching storage). |
| nginx / TLS / SSE / uploads | Config in repo is adequate for SSE and 10 MB uploads; real TLS config unverifiable. No SSE heartbeat is a mobile-network risk. |
| CORS | Irrelevant for native HTTP; needs work only for WebView shells. |
| Health checks | Adequate for container restarts; no external monitoring. |
| Monitoring/logging | Weak. No crash reporting, no alerting, unbounded Docker logs. |
| Backups | DB via Neon (assumed); **MinIO is a single-point-of-failure volume with no backup**. |
| 1 vCPU capacity | Shared CPU with JVM, LLM calls, scheduled jobs and browser automation. Android adds request volume and long-lived SSE connections; fine for small numbers, tight under load. 20 Tomcat threads / 100 connections is the hard ceiling. |
| FCM | Outbound-only from the backend to Google; no inbound port or nginx change. The VM's outbound HTTPS is already used for LLM APIs. Needs a device-token table, an FCM sender class, service-account credentials (secret), and a trigger. |
| Extra infra | See recommendations. |

---

## 4. Blockers and gaps, ranked

**Blockers (must fix before shipping a real Android app)**

- B1. **No token refresh endpoint.** 60-minute access tokens with no refresh (`AuthController.java:28,35`; `application.yml:657-660`). Native app UX and security are both poor without it. Needs a refresh endpoint plus use of the already-provisioned `refresh_tokens` table, with rotation and revocation, which is backend work (not infra, but it gates Android).
- B2. **Unverified production TLS/nginx.** The 443 config is not in the repo (`careerpilot.conf:58`; `DEPLOYMENT_ORACLE_CLOUD.md:234-238`) and the live host did not respond from the audit machine. Android cannot be validated against a server whose config and certificate state is unknown. At minimum, a certificate-expiry/auto-renew check and the 443 block should be captured in the repo.
- B3. **Privacy policy URL does not exist** (nothing found). Google Play requires one for any app handling personal data (resumes, email), plus the Data Safety form.

**High**

- H1. MinIO data has no backup (`docker-compose.yml:68-69`; `backup.sh:5-7`).
- H2. No SSE heartbeat; 180 s hard cap (`CopilotController.java:34`) and cold-start provider calls can look dead to a mobile client or carrier proxy. Client-side timeouts and reconnect UX need a defined contract.
- H3. No app-version / force-update mechanism, so an old Android build with an incompatible API cannot be told to upgrade. Android releases are slow to propagate, which makes this more important than on web.
- H4. No crash/observability tooling and no external uptime monitor; an outage would be noticed by users first.

**Medium**

- M1. Upload hardening: no MIME/extension allow-list, client filename in S3 key, whole file in memory (`ResumeService.java:34-50`, `S3StorageService.java:40-50`).
- M2. Docker log rotation absent (disk fill risk on a long-lived VM).
- M3. `RateLimitFilter` is off by default and trusts the first `X-Forwarded-For` value (`RateLimitFilter.java:96-102`). Behind nginx that header is appended (`proxy_add_x_forwarded_for`), so a client-supplied value would be the first entry and could spoof the bucket key; this matters once the limiter is enabled for a public mobile API. It is also keyed by IP, and mobile carriers use CGNAT, so many users can share one IP.
- M4. Public `/api/diagnostics/**` is unauthenticated (`SecurityConfig.java:65`). Already a web concern; more visible once the API is a documented public surface.
- M5. CORS allowed-headers list is narrow (only relevant for WebView).

**Low**

- L1. DuckDNS hostname is fine for testing but weak for a published app (no SLA; a custom domain is better for Play listing, Digital Asset Links and email).
- L2. nginx header comment vs. config disagree on whether `/` goes to Vercel or to the container (`careerpilot.conf:54` vs `:101`).

---

## 5. RECOMMENDATIONS

Ordered by priority. None were implemented.

1. **Design and build refresh-token auth** (rotation, revoke on logout, device-scoped), before any Android release. Keep the web flow compatible.
2. **Capture the real prod nginx/TLS config into `deployment/nginx/`** (443 block, `http2`, HSTS, certificate renewal timer), then re-run a live check. Record the cert expiry date in the runbook.
3. **Host a privacy-policy page** on a stable HTTPS URL (Vercel static page is enough) and prepare the Play Data Safety answers (email, name, resume content, AI processing by third-party LLM providers are all relevant disclosures).
4. **Back up MinIO** (e.g. scheduled `mc mirror` to OCI Object Storage, which has a free allowance) and document restore; confirm the Neon PITR window.
5. **Add a lightweight client-contract endpoint**: `GET /api/app/config` (public) returning `minSupportedVersion`, `latestVersion`, maintenance flag. Gate by env vars, keep it cheap. Cheaper than any third-party remote-config tool at this scale.
6. **SSE robustness**: send a periodic comment/heartbeat event (every ~15 s) and document a client retry policy; consider an explicit idempotency key so a retried POST does not create a duplicate conversation turn.
7. **Device-token + FCM design (when push is wanted)**: new `device_tokens(user_id, org_id, token, platform, app_version, last_seen)` migration; send via Firebase Admin SDK or the FCM HTTP v1 API from the backend; the service-account JSON is a new secret for `careerpilot.env` (never committed). Trigger candidates already exist in the codebase (interview reminders, daily brief, approval-needed), but sending must be flag-gated like everything else.
8. **Crash reporting and monitoring**: Firebase Crashlytics (free) on the client; an external uptime check on `/actuator/health` (free tier of a hosted pinger); a Prometheus scrape or simple log alert only if volume warrants it.
9. **Harden uploads**: MIME/extension allow-list (PDF/DOCX), sanitise filename in the key, stream instead of `getBytes()`, return a DTO instead of the entity.
10. **Docker log rotation** (`json-file` with `max-size`/`max-file`) in compose, applied with the same care as any compose change on the live VM.
11. **If a WebView/TWA is chosen**: add its origin to `CORS_ALLOWED_ORIGINS`, widen allowed headers deliberately, and host `/.well-known/assetlinks.json` (it must be served over HTTPS at the root of the domain, `application/json`, without redirects, so it belongs on whichever host serves that domain: nginx static `location` or Vercel `public/.well-known/`).
12. **Before enabling the rate limiter for mobile**: key on the proxy-trusted client address, not the first XFF entry, and size limits for CGNAT.
13. **Capacity**: before launch, load-test SSE concurrency and `/api/auth/login` (BCrypt cost 12, `SecurityConfig.java:43`, is CPU heavy on one vCPU, and a mobile launch spike will hit it). Treat the Tomcat 20-thread ceiling and one vCPU as the scaling limit. The next step up would be a second VM or a larger shape, not extra containers on the same core.
14. **CDN**: not needed. Android downloads are small authenticated API payloads; a CDN adds nothing for them. Static assets are on Vercel already.

### Additional infra needed, summary

| Item | Needed? |
|---|---|
| CDN | No |
| FCM push | Only if push is in scope; outbound-only, no new inbound infra |
| Crash reporting | Yes (Crashlytics or equivalent), client-side |
| Force-update config | Yes (small backend endpoint, see 5) |
| `assetlinks.json` hosting | Only if App Links or WebView/TWA are used; trivial static file |
| Privacy-policy hosting | Yes, required by Google Play |
| MinIO backup target | Yes |
| External uptime monitoring | Recommended |

---

## 6. Rough incremental monthly cost (Android support)

Assumptions: up to ~500 monthly active Android users; each makes ~100 API calls/month averaging ~20 KB, plus ~20 Copilot streams of ~30 KB, plus ~2 resume downloads of ~100 KB. That is roughly 3-5 MB per user per month, so about 2-3 GB/month total. The VM, Neon plan and LLM provider quotas stay as they are. Prices are approximate and from general knowledge; they should be checked against current provider pages before budgeting.

| Item | Monthly | One-time | Notes |
|---|---|---|---|
| Google Play developer account | 0 | USD 25 | Required to publish |
| FCM push | 0 | 0 | Free, no quota charge |
| Crashlytics / Firebase Analytics | 0 | 0 | Free tier |
| Extra egress from Oracle VM | ~0 | 0 | Oracle's free/allowance tiers typically cover several TB; 2-3 GB is negligible (allowance on this account NOT VERIFIED) |
| Neon | 0 to existing plan | 0 | Android adds queries on the same DB; a larger plan could be needed only if compute-hours or storage rise materially |
| LLM provider cost | Scales with Android AI usage | 0 | Likely the only cost that grows with users; the gateway already fails over across free/low-cost providers, but those free tiers have rate limits that Android traffic will consume faster |
| Privacy page hosting | 0 | 0 | Vercel static page |
| Custom domain (recommended, optional) | ~1 (USD 10-15 per year) | 0 | Replaces DuckDNS for Play listing/email |
| MinIO backup to object storage | ~0-1 | 0 | A few GB of resumes; OCI free allowance likely covers it (NOT VERIFIED) |
| External uptime monitor | 0 | 0 | Free tier of a hosted pinger |
| VM upgrade if capacity requires | USD 0 to ~15-30 | 0 | Only if load testing shows the single vCPU is saturated; shape/pricing NOT VERIFIED |

Expected incremental recurring cost at the stated scale: **about USD 0-2 per month**, plus the USD 25 one-time Play fee. The realistic cost risk is not infrastructure but AI provider quota and a possible VM upsize if Android adoption is much higher than assumed.

---

## 7. What I did not check

- Frontend code (`Register.tsx` hit on the privacy/consent grep was not read; the web app's behaviour on 401, token storage and Copilot client were not reviewed).
- Controllers outside Resume, Copilot and Auth, including whether every one enforces `userId` ownership.
- `agent-service` internals beyond its compose/health entries.
- `setup-env.sh`, `deploy.sh`, `rollback.sh`, `install-docker.sh` line by line; `verify.sh` only to line 80.
- The real VM: nginx, certificates, firewalld, OCI security list, disk usage, memory use today.
