# Rate limiting configuration (Android Phase 1 — Agent E)

Replaces the dark, in-memory, spoofable `RateLimitFilter` with a Redis-backed distributed limiter.
Verified-in-repo = covered by unit tests / config binding tests. **Nothing here was run against a real
Redis, a real nginx, or production** (no Docker, no prod access).

## 1. What was wrong (reproduced against source)

| Finding | Evidence in source | Status |
|---|---|---|
| Limiter off by default; no deploy file sets the flag | old `security.rate-limit.enabled: ${...:false}` | fixed: default `true` (`local` profile `false`) |
| Key = left-most `X-Forwarded-For` (client-writable) | old `RateLimitFilter.clientIp` | fixed: `ClientIpResolver` |
| nginx *appended* client XFF (`$proxy_add_x_forwarded_for`) | old `careerpilot.conf` | fixed: `X-Forwarded-For $remote_addr` |
| **New:** with `server.forward-headers-strategy: framework`, Spring's `ForwardedHeaderFilter` (highest precedence) removes `X-Forwarded-For` from the request the rest of the chain sees (it is in the filter's `FORWARDED_HEADER_NAMES`; confirmed by reading the spring-web 7.0.8 class). The old filter therefore saw no header and keyed everyone on the proxy's address (one shared bucket) once enabled. | `application.yml` `server.forward-headers-strategy`; spring-web class constants | fixed: resolver reads the header from the innermost (container) request; unit-tested with a header-hiding wrapper |
| In-memory counters: per-JVM, lost on restart | old filter | fixed: Redis |
| No per-account login throttle | — | added |

`request.getRemoteAddr()` semantics: strategy is `framework`, **not** `native`, so Tomcat's RemoteIpValve is
inactive and `getRemoteAddr()` is the TCP peer. `ForwardedHeaderFilter` does not alter it. Behind the
VM's host nginx → published `127.0.0.1:8080`, the container sees the peer as the Docker bridge
gateway (`172.x.0.1`), not `127.0.0.1` (**inferred from Docker's port-publish behaviour, not measured on the VM**) — hence `172.16.0.0/12` in the default trusted list.

## 2. Design

```
client → nginx (overwrites X-Forwarded-For with $remote_addr; coarse limit_req on /api/auth/)
       → Spring: [ForwardedHeaderFilter] → … → RateLimitFilter (pre-auth, IP/account) → JwtAuthFilter → … 
       → DispatcherServlet → UserRateLimitInterceptor (post-auth, per user) → controller
```

* **Filter position unchanged** (before `JwtAuthFilter`, `SecurityConfig` untouched; the bean's only change is constructor collaborators).
* **Keying decision (pre-auth vs per-user):** the filter cannot see the user (it runs before JWT auth). Options were
  (a) parse the JWT subject in the filter, or (b) key by IP pre-auth and do per-user limits after auth. Chosen **(b)**: (a) would
  duplicate JWT validation (Agent D's area) and an *unverified* subject is attacker-chosen, so it could mint unlimited buckets or burn a victim's;
  (b) uses the verified `AuthenticatedUser` principal. The interceptor is registered through its own `WebMvcConfigurer`
  (`RateLimitWebConfig`), not `SecurityConfig`. It only handles `DispatcherType.REQUEST`, so SSE async/error dispatches are never re-counted or broken.
* **Algorithm:** fixed window, one atomic Lua call per window (`INCR`, `PEXPIRE` on first hit, TTL self-heal, returns count + PTTL).
  Each class has a *burst* window and an optional longer *sustained* window; a burst-rejected hit does not consume sustained budget.
  Fixed-window caveat: up to 2× the limit can pass across a window boundary; acceptable for brute-force/abuse control.
* **Storage:** `RateLimitStore` interface → `RedisRateLimitStore` (existing `StringRedisTemplate`) and `LocalRateLimitStore` (fallback). Keys `rl:<class>:<b|s>:<subject>`; login-account subject is `sha256(lower(email))[0..16 bytes]` — no email in Redis or logs.

### Reuse evaluation (dependency decision)
* `bucket4j` / `resilience4j-ratelimiter`: Bucket4j is **not** in `pom.xml`; Resilience4j is (retry/circuit-breaker) but its RateLimiter is per-JVM, not distributed.
* Bucket4j's Redis support needs an extra module and a Lettuce/Redisson proxy-manager, token-bucket state per key, and its own failure handling — more surface than needed.
* Need = "N hits per window per key, atomically, shared". That is ~25 lines of Lua + a 40-line store on the Redis client we already ship.
* **Decision: no new dependency.** Revisit if smoother token-bucket behaviour (no boundary double-burst) becomes a requirement.

## 3. Classes, keys and defaults

| Class | Applies to | Key | Burst | Sustained | Env overrides |
|---|---|---|---|---|---|
| `login-ip` | `POST /api/auth/login` | client IP | 5 / 60 s | 30 / 1 h | `SECURITY_RATE_LIMIT_LOGIN_BURST`, `_LOGIN_SUSTAINED` |
| `login-account` | same request (email in body) | email hash | 10 / 15 min | — | `SECURITY_RATE_LIMIT_LOGIN_ACCOUNT_BURST` |
| `register` | `POST /api/auth/register` | IP | 3 / 60 s | 10 / 1 h | `_REGISTER_BURST`, `_REGISTER_SUSTAINED` |
| `refresh` | `POST /api/auth/refresh` | IP | 30 / 60 s | 300 / 1 h | `_REFRESH_BURST` |
| `auth-other` | any other `/api/auth/**` (logout, future routes) | IP | 20 / 60 s | — | `_AUTH_OTHER_BURST` |
| `ai` | POST `/api/copilot/stream`, `/api/workflows/run`, `/api/workflows/*/resume`, `/api/skill-gap/*/run`, `/api/resumes/*/(re)analyze`, `/api/**/analyze` | userId | 15 / 60 s | 200 / 1 h | `_AI_BURST`, `_AI_SUSTAINED` |
| `general-user` | every other authenticated `/api/**` | userId | 300 / 60 s | — | `_GENERAL_USER_BURST` |
| `general-ip` | everything non-exempt, pre-auth | IP | 600 / 60 s | — | `_GENERAL_IP_BURST` |

All env names are prefixed `SECURITY_RATE_LIMIT_`. Only the counts have named env vars; window lengths are fixed in `application.yml` (edit there, or use Spring relaxed binding such as `SECURITY_RATE_LIMIT_AI_BURSTWINDOWSECONDS`, which is untested).
Other settings: `SECURITY_RATE_LIMIT_ENABLED` (default `true`; the `local` profile defaults `false`), `SECURITY_RATE_LIMIT_TRUSTED_PROXIES`, `security.rate-limit.local-fallback-max-keys` (50 000), `security.rate-limit.redis-backoff-seconds` (10), `REDIS_URL`, `REDIS_TIMEOUT` (500ms), `REDIS_CONNECT_TIMEOUT` (1s).

**Exempt:** `OPTIONS` preflight, `/actuator/health[/**]`, `/api/diagnostics/**` (still public by design — residual: unauthenticated, unlimited; consider the coarse nginx zone or auth, flagged in notes).
**Sizing caveat:** mobile carriers use CGNAT, so many users share one IP. `general-ip` (600/min) and the `login-ip` burst are IP-based; raise them if real users hit 429 on shared NATs. The per-account/per-user classes are unaffected by NAT.
**Per-account lockout trade-off:** `login-account` counts attempts, not failures (outcome is unknown pre-controller), so an attacker can delay a victim's login ≤15 min per 10 attempts. Accepted; the alternative is no per-account protection.

**Response:** `429` with `Retry-After: <seconds>` and JSON `{"timestamp","status":429,"error":"Too Many Requests","message":"Too many requests. Please retry after N seconds."}` (same keys as `RestAuthenticationEntryPoint`). Enforcement outage on a sensitive class: `503` + `Retry-After`. No IPs, keys or Redis details in bodies. **CORS concern (Agent B's file):** `Retry-After` is not CORS-safelisted — the web frontend cannot read it unless `SecurityConfig.corsSource` adds `setExposedHeaders(List.of("Retry-After"))`. Native Android is unaffected.

## 4. Redis failure policy (tested with a fake store)

1. Redis call fails (timeout/connection/`null` reply) → Redis is skipped for `redis-backoff-seconds`, then retried; the bounded local limiter enforces the **same** limits meanwhile. Counters are per-JVM and reset at the switch (acceptable on a single backend instance).
2. Local table full (key flood while degraded) → **auth classes: 503 + Retry-After (fail closed)**; **general/AI classes: allow (fail open)**.
3. No Redis bean at all → same as (1) permanently, one startup warning.
4. Failure logs are `ERROR`, throttled to one per 30 s per condition; rejection logs are throttled to one per 10 s.
Auth is therefore never unlimited, and login stays usable (bounded) during a Redis outage. Lettuce's 60 s default command timeout was replaced by 500 ms so a dead Redis cannot stall request threads (this also applies to the existing cache classes).

## 5. Trusted proxies / client IP

`security.rate-limit.trusted-proxies` — CIDR list, default `127.0.0.1/32,::1/128,172.16.0.0/12`.
Algorithm: peer = `getRemoteAddr()`; if the peer is **not** trusted → use the peer, ignore all headers. If trusted → walk `X-Forwarded-For` (all header lines joined) **right to left**, skip trusted hops, return the first untrusted IP; any malformed/non-literal entry (no DNS is ever done), or an all-trusted chain → the peer. The left-most value is never preferred. Invalid CIDRs in config are skipped with a warning (never fatal).
`172.16.0.0/12` is the Docker bridge/compose range (default bridge `172.17/16`, compose networks `172.18+`); the cost is that any container on those networks may set XFF — acceptable because only the compose services share them. Tighten to your actual bridge subnet (`docker network inspect`) once measured.
**Proxy chain requirement (OCI):** exactly one trusted hop — host nginx — which must *overwrite* `X-Forwarded-For` with `$remote_addr` (done in `deployment/nginx/careerpilot.conf`). If you ever put a CDN/OCI load balancer in front of nginx, nginx must use `real_ip_header`/`set_real_ip_from` for that hop, or the limiter will key on the LB.
`AuditService.clientIp` (not my file) still reads the left-most XFF — see notes.

## 6. nginx / TLS template (NOT verified live — documentation only)

The repo conf is HTTP-only; the live 443 block is certbot-managed on the VM and not in the repo. Template to capture/compare against:
```nginx
# TEMPLATE — unverified, adapt server_name/cert paths; certbot normally writes the ssl_* lines.
server {
    listen 443 ssl;  listen [::]:443 ssl;  http2 on;
    server_name careerpilot-ai.duckdns.org;
    ssl_certificate     /etc/letsencrypt/live/careerpilot-ai.duckdns.org/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/careerpilot-ai.duckdns.org/privkey.pem;
    ssl_protocols TLSv1.2 TLSv1.3;
    server_tokens off;
    add_header Strict-Transport-Security "max-age=31536000; includeSubDomains" always;  # only after HTTPS is confirmed everywhere; add `preload` deliberately, not by default
    # …then the same locations as the :80 server (api / health-deny / frontend), same X-Forwarded-For $remote_addr.
}
server { listen 80; server_name careerpilot-ai.duckdns.org; return 301 https://$host$request_uri; }
```
Remember `add_header` is not inherited into a location that defines its own `add_header` (the `/api/` location repeats the set).

## 7. Running the real-Redis test later

```bash
docker run --rm -d --name rl-redis -p 6379:6379 redis:7-alpine
cd backend
RATELIMIT_TEST_REDIS_HOST=localhost mvn -B test -Dtest=RedisRateLimitStoreIT
docker rm -f rl-redis
```
It is skipped (not failed) when the env var is unset. Also smoke-test end to end after deploy: 6 rapid bad logins from one IP → 6th is `429` with `Retry-After`; then stop Redis and confirm login still works but is bounded, and `docker compose logs backend` shows the throttled `RateLimit: Redis unavailable` line.
