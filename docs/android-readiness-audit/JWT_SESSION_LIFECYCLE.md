# JWT & Session Lifecycle (Phase 1, Agent D)

Closes audit finding **B3** (no refresh / logout / revocation) for the backend and the React client.
Password reset/change, account deletion and data export are **out of Phase 1 scope**.

## 1. Design in one page

| Aspect | Decision |
|---|---|
| Access token | HS256 JWT (jjwt, explicit `HS256`). Claims: `sub`, `iss=careerpilot`, `aud` (default `careerpilot-api`), `jti` (random UUID), `iat`, `exp`, `org`, `email`, `role`. TTL **15 min** by default. |
| Verification | `JwtService.parse` enforces signature, `exp`, issuer **and** audience. `alg:none`/unsigned, wrong key, tampered payload, wrong/missing `aud`, wrong `iss`, expired → rejected by `JwtAuthFilter` (request proceeds unauthenticated → 401). |
| Refresh token | Opaque, 256 bits from `SecureRandom`, Base64URL (43 chars). **Never stored raw** — only `SHA-256` hex in `refresh_tokens.token_hash`. Not a JWT. |
| Rotation | Every successful `POST /api/auth/refresh` returns a **new** refresh + access token and marks the presented token rotated (single use). |
| Families | One login = one family (`family_id`). Rotated children stay in the family. |
| Reuse detection | Presenting an already-rotated token **after** the grace window revokes the entire family (`REUSE_DETECTED`, audited). Inside the window (default 5 s) it is rejected with 401 and nothing is revoked (benign double-submit). |
| Expiry | **Absolute** per family: a child inherits its parent's `expires_at` (30 days from login). Rotation does *not* extend it. |
| Concurrency | Check-and-rotate runs in one transaction holding `SELECT … FOR UPDATE` (`PESSIMISTIC_WRITE`) on the token row. |
| Access-token revocation | **None.** See §4. |

### Sliding vs absolute (choice and trade-off)
Absolute. A stolen-but-rotated chain can therefore never live beyond 30 days from the original login, and users
re-authenticate with a password at least monthly. Sliding would give "stay logged in forever if active", which is
friendlier but means a compromised session that keeps rotating never expires. If product wants sliding later,
change one line in `RefreshTokenService.rotateLocked` (`expiresAt(now + ttl)`), ideally with a hard cap column.

## 2. API contract (identical for Web and a future Capacitor/native client)

All under `/api/auth/**` (`permitAll` in `SecurityConfig`; the endpoints do their own checks).

| Endpoint | Body | Success | Failure |
|---|---|---|---|
| `POST /register`, `POST /login` | unchanged | 200 `AuthResponse` — **all previous fields kept**, plus `refreshToken` | unchanged |
| `POST /refresh` | `{ "refreshToken": "…" }` | 200 `AuthResponse` with **new** `accessToken` + **new** `refreshToken` | **401** `"Invalid or expired session"` for *every* failure (unknown, expired, revoked, replayed, user disabled/deleted). Reason is only in the audit log. |
| `POST /logout` | `{ "refreshToken": "…" }` (optional) | **204 always** — idempotent; revokes that token's whole family; unknown/missing token is indistinguishable from success | — |
| `POST /logout-all` | none; `Authorization: Bearer <access>` | 204; revokes every family of the caller | 401 without a valid access token |

`expiresInMinutes` in `AuthResponse` now reflects the configured access TTL (15).

Client rules (normative):
1. Persist the **newest** refresh token before using it; the old one is dead the moment the server answers.
2. Refresh on 401 (or proactively before `exp`), **single-flight** (one shared in-flight refresh; parallel calls await it), retry the original request **once**.
3. On any definitive refresh failure (401/400/403) wipe local credentials and go to login. Do not wipe on network errors/5xx.
4. Send `POST /logout` best-effort on sign-out, then clear local state regardless of the result.
5. Never log, URL-encode, or put tokens in analytics/crash reports/deep links.

### Web (implemented)
`frontend/src/lib/auth.ts` (zustand, persist key `careerpilot-auth` unchanged; adds `refreshToken`),
`frontend/src/lib/api.ts` (single-flight `refreshAccessToken`, axios 401 interceptor with `_retry`, `signOut()`),
`frontend/src/lib/copilotStream.ts` (fetch path: one refresh + one retry), `UserMenu` calls `signOut()`.
Existing logged-in users have no refresh token: on 401 they are logged out exactly as before.
**Known weakness (unchanged from audit §1.10):** tokens live in `localStorage`, readable by any XSS. Phase 1 does not change that.

### Future Capacitor / native client (contract only — not built)
Same endpoints and rules. Keep the refresh token in Android Keystore-backed encrypted storage (Tink/Keystore),
the access token in memory only, use an OkHttp `Authenticator`/mutex for single-flight refresh, and on a
reuse-detected 401 wipe local state. `device_label` (and `user_agent`) columns exist for a future client to name
its session; the API does not yet accept a label.

## 3. Flows

```
login ─► new family F, token R1 ─► client stores R1
refresh(R1) ─► R1.rotated_at=now, R2 (same F, same expires_at) ─► client stores R2
refresh(R1) again
   ├─ within 5 s of rotation ─► 401, nothing revoked (double-submit)
   └─ after 5 s ─► F fully revoked (REUSE_DETECTED, audit), 401; R2 holder is cut off too → must log in
logout(R2) ─► F revoked (LOGOUT)         logout-all ─► every family of user revoked (LOGOUT_ALL)
user SUSPENDED/deleted ─► refresh 401, F revoked (USER_INACTIVE)
```
Reuse of a *stolen* token cannot be told apart from reuse by the legitimate client: both outcomes revoke the family,
which is the intended fail-safe (the legitimate user simply logs in again).

Audit events (via `AuditService`, only when `security.audit.enabled=true`; never contain tokens):
`TOKEN_REFRESHED`, `LOGOUT`, `LOGOUT_ALL`, `REFRESH_REUSE_DETECTED`.

## 4. What logout does NOT do (honest limits)
Access tokens are stateless and not checked against the database. After logout, `logout-all`, a reuse-detection
revocation or even user suspension, an **already-issued access token stays valid until its `exp`** (≤ 15 min by default).
That window is the maximum exposure; it is why the TTL was cut from 60 to 15 minutes. `JwtAuthFilter` also still does not
re-read the user, so a role change/disable takes effect at next refresh (disable) or next login (role), not instantly.
A denylist keyed by `jti` (the claim now exists) or a per-user token-version claim is the follow-up if instant revocation is required.

Also not covered: the lost-response case — if a refresh response is lost after the server rotated, the client's retry with the
old token beyond the 5 s grace is indistinguishable from theft and revokes the family (user re-logs in). The web client avoids
double-sends via single-flight; native clients must persist before use.

## 5. Configuration (`application.yml`, `security.jwt.*`)

| Property | Env | Default |
|---|---|---|
| `access-token-ttl-minutes` | `SECURITY_JWT_ACCESS_TTL_MINUTES` | 15 |
| `audience` | `SECURITY_JWT_AUDIENCE` | `careerpilot-api` |
| `refresh-token-ttl-days` | `SECURITY_JWT_REFRESH_TTL_DAYS` | 30 (absolute) |
| `refresh-reuse-grace-seconds` | `SECURITY_JWT_REFRESH_REUSE_GRACE_SECONDS` | 5 |
| `refresh-cleanup-retention-days` | `SECURITY_JWT_REFRESH_CLEANUP_RETENTION_DAYS` | 7 |
| `refresh-cleanup-enabled` / `refresh-cleanup-cron` | `SECURITY_JWT_REFRESH_CLEANUP_ENABLED` | true / `0 30 3 * * *` |

**Deploy impact:** because `aud` is now enforced, access tokens minted by the previous build (no `aud`) are rejected after deploy;
every user is forced to log in once. Users logged in before the deploy have no refresh token, so they re-login normally.

## 6. Concurrency and what is / isn't tested
Implemented: `RefreshTokenRepository.findByTokenHashForUpdate` (`@Lock(PESSIMISTIC_WRITE)`) inside a `TransactionOperations` block in
`RefreshTokenService.rotate`. Outcomes are *returned*, not thrown, because a thrown exception would roll back the family revocation a reuse detection must persist.
Tested (`RefreshTokenServiceTest`): the full state machine and a 16-thread same-token race against an in-memory fake that models row-lock-until-end-of-transaction;
exactly one thread wins, 15 see "already rotated", exactly 2 rows exist.
**Not covered (no Docker/Testcontainers here):** that Postgres + Hibernate actually emit `FOR UPDATE` for the JPQL, commit visibility/isolation, and the bulk-update JPQL
(`revokeFamily`, `revokeAllForUser`, `deleteStale`) executing against real SQL. Run the verification steps in `DATABASE_MIGRATION_AND_ROLLBACK.md` and add a Testcontainers
concurrency test where Docker is available.

## 7. Hooks for later phases
`RefreshTokenService.revokeAllForUser(userId, RefreshTokenService.REASON_PASSWORD_CHANGE)` is the call password reset/change must make. Not wired (out of scope).
