# Agent E notes — rate limiting, proxy trust, nginx, Redis (Phase 1)

Branch: `worktree-agent-ab2361baa3c9d926b` (local only, not pushed). Config reference: `../RATE_LIMITING_CONFIGURATION.md`.

## Changed
* `backend/.../security/RateLimitFilter.java` — rewritten (pre-auth IP / account limiting, 429/503 + `Retry-After`).
* `backend/.../security/ratelimit/*` — new: `RateLimitStore` (+`Redis`/`Local` impls), `RateLimitService` (policy + failure handling), `ClientIpResolver`, `RateLimitPaths`, `RateLimitProperties`, `UserRateLimitInterceptor` + `RateLimitWebConfig` (post-auth per-user), helpers.
* `application.yml` — `security.rate-limit` block replaced (old `auth-per-minute`/`api-per-minute` were read by nothing else); `spring.data.redis.timeout/connect-timeout` added (500ms / 1s). `application-local.yml` — limiter default off for dev.
* `deployment/nginx/careerpilot.conf`, `docker-compose.yml` (redis block only), `careerpilot.env.example` (comments only).
* Old `RateLimitFilterTest` replaced (it tested the removed constructor/behaviour); every behaviour it covered — disabled no-op, limit exceeded → 429, auth/API independent, exempt paths — is covered again, plus the new cases.
* Not touched: `SecurityConfig`, auth/JWT, admin controllers, agent-service.

## nginx changes (repo file only; `nginx -t` was NOT run — no nginx/Docker here)
1. `/agent/` location **removed** (comment explains; agent unreachable via the public proxy).
2. `X-Forwarded-For $remote_addr` (overwrite) on `/api/` and `/`; `X-Real-IP`, `X-Forwarded-Proto` kept.
3. Headers: added `Permissions-Policy`, `server_tokens off`; `/api/` has its own full set (strict CSP `default-src 'none'; frame-ancestors 'none'`, `X-Frame-Options DENY`, `Cache-Control no-store`) because `add_header` is not inherited once a location defines one. Existing CSP with `'unsafe-inline'` kept on the server block (Swagger is disabled by the prod profile and not proxied; tighten when the frontend is served from here). HSTS **not** added to the HTTP block (ignored over HTTP); TLS template in the config doc, labelled unverified.
4. Outer `limit_req` (60 r/min per peer IP, burst 40, only `/api/auth/**` via a `map` key; status 429).
5. `/actuator`, `/swagger-ui`, `/v3/api-docs` → explicit `404` (they were never proxied to the backend — they fell through to the frontend location — so this is defensive). SSE settings (`proxy_buffering off`, 180 s timeouts, no gzip for event-stream) unchanged.
6. Certbot caveat: if the VM's file was edited in place by certbot, copying this file over it would drop the 443 block. Merge by hand; capture the live file into the repo.

## Verified in repo (unit/config tests, offline)
Tests: 60 passed + 1 skipped (the opt-in real-Redis IT), across `RateLimitFilterTest`, `RateLimitServiceTest`, `ClientIpResolverTest`, `RateLimitPathsTest`, `LocalRateLimitStoreTest`, `RedisRateLimitStoreTest` (mocked template), `UserRateLimitInterceptorTest`, `RateLimitYamlBindingTest` (real `application.yml` binding + env override). Covered: limit/429/window reset, per-class thresholds, `Retry-After`, per-user and per-IP independence, per-account login limit with body replay, XFF spoofing from untrusted peer and via trusted proxy, header hidden by `ForwardedHeaderFilter`-style wrapper, Redis down → bounded fallback, local-exhausted → 503 (auth) / allow (API), backoff skip and recovery, disabled flag, exempt paths and OPTIONS, SSE async dispatch skipped.

## NOT verified
* Lua script and `RedisRateLimitStore` against a real Redis — `RedisRateLimitStoreIT` is written (opt-in via `RATELIMIT_TEST_REDIS_HOST`) but **not run**; command in the config doc.
* Full Spring context boot with the new beans (only unit/binding tests ran; full `mvn test` not run — scope was targeted tests). Lettuce timeouts under a real outage.
* nginx syntax/behaviour, TLS/HSTS, whether the VM's live nginx matches the repo, the peer address the container actually sees (`172.x.0.1` assumed), `--requirepass ""` behaviour with an empty password.
* Redis `requirepass` change not deployed; **if you set `REDIS_PASSWORD` you must also set `REDIS_URL=redis://:<pw>@redis:6379`** or the backend will fail to authenticate (limiter would degrade to local, caches fail).

## Findings / concerns for the architect
1. **Redis had no auth** (compose): it is network-internal with no published port, so exposure was low; auth is now optional via `REDIS_PASSWORD` (default behaviour unchanged).
2. **XFF was invisible behind `framework` forward-headers** (see config doc §1): the previous limiter would have shared one bucket for all users even if enabled.
3. **`AuditService.clientIp` still trusts the left-most XFF** (Agent D/others' area; same flaw as the old limiter, and also blind to the stripped header). Suggest reusing `ClientIpResolver.resolve(request)` (public bean).
4. **CORS (Agent B):** expose `Retry-After` (`setExposedHeaders`); `allowedHeaders` omits e.g. `X-Requested-With`/custom app headers — add deliberately if Android/web clients need any. `allowCredentials(true)` with exact origins is fine.
5. `/api/diagnostics/**` remains public and exempt from limiting (per instructions); each call is cheap but unauthenticated.
6. Other AI POST endpoints outside the listed patterns (e.g. tailoring, cover letter triggers) only get the general 300/min user limit; extend `RateLimitPaths.AI_POST_PATTERNS` after reviewing them.
7. Auth classes depend on D's endpoints: `refresh`/`logout` paths match by URL (`/api/auth/refresh`, any other `/api/auth/**`), no coupling to D's classes.
8. Per-IP limits and CGNAT: see config doc; tune after observing 429 rates.
