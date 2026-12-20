# Agent D notes — JWT/session lifecycle

Scope delivered: backend refresh/rotation/logout/logout-all, V95, JWT hardening (aud/jti/iss/explicit HS256, 15-min TTL), React single-flight refresh. See `../JWT_SESSION_LIFECYCLE.md` and `../DATABASE_MIGRATION_AND_ROLLBACK.md`.

## Files
Backend: `security/JwtService`, `service/AuthService`, `api/AuthController`, `api/dto/AuthDtos`, `domain/RefreshToken`, new `repo/RefreshTokenRepository`, `service/RefreshTokenService`, `security/RefreshTokenCleanupScheduler`, `V95__refresh_token_sessions.sql`, `application.yml` (`security.jwt` block only).
Frontend: `lib/auth.ts`, `lib/api.ts`, `lib/copilotStream.ts`, `components/app-shell/UserMenu.tsx`, `pages/Login.tsx` + `pages/Register.tsx` (one-line: pass `refreshToken` to `login`).
Tests: `RefreshTokenServiceTest`, `JwtAuthFilterTest`, `AuthControllerSessionTest`, one case added to `AuthServiceTest` (constructor gained a `RefreshTokenService` arg), `frontend/src/lib/api.refresh.test.ts`.

## Integration points for other agents
- **Agent A**: `AuthService.register` still contains the `.role("OWNER")` line, untouched; I only changed method signatures around it (`register(req)` now delegates to `register(req, userAgent)`) and `token(u)`→`token(u, userAgent)`. Expect a textual merge near the register method.
- **Agent B**: `/api/auth/**` is already `permitAll`; no SecurityConfig change needed. `logout-all` authenticates itself from the SecurityContext populated by `JwtAuthFilter`.
- **Agent E**: rate-limit exactly `/api/auth/refresh`, `/api/auth/logout`, `/api/auth/logout-all`.
- Migrations: V95 taken. Next free is V96.

## Decisions / deviations worth review
1. `aud` enforcement invalidates all pre-deploy access tokens (one forced re-login). Intended per decision; flagged because it is user-visible.
2. Web client does **not** clear the session on network errors/5xx during refresh (only on 400/401/403) — slightly kinder than "any failure logs out"; rationale in `api.ts`.
3. Outcomes are returned (not thrown) from `RefreshTokenService.rotate`, otherwise the family revocation would be rolled back with the exception.
4. No FK on `parent_id/replaced_by_id`; no IP column. Rationale in the migration.
5. `AuthService.login` still does not check `User.status` (audit finding §1.1) — outside this task's list; refresh does check it.
6. `JwtService` still logs the secret fingerprint at startup (audit L1) — untouched.
7. Concurrency proof is against a lock-modelling fake, not a real DB (see §6 of the lifecycle doc).

## Test results
See final report in the commit message / agent summary.
