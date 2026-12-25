# Phase 1 Threat Model (STRIDE-oriented, shared Web + Android backend)

Assets: user accounts and resumes (PII), AI provider quota/cost, admin functions, JWT signing key, agent-service, Neon DB.
Actors: anonymous internet client, authenticated normal user, malicious tenant, compromised mobile device/XSS-stolen token, internal network peer.

| Threat | Vector | Control after Phase 1 | Residual |
|---|---|---|---|
| Elevation to admin | Register -> OWNER; permissive role sets | USER default, ADMIN-only `AdminGuard` + URL rules, tested across path/method variants | Role in JWT lives up to 15 min; existing admin promotion is a manual approved step |
| Unauthenticated operations | permitAll on enterprise/company/diagnostics | Authenticated + ADMIN; public list = auth, health, info | Non-admin UI badges degrade (cosmetic) |
| IDOR / tenant leak | Entity binding, unscoped lookups | DTOs, server-set ids/org/user, scoped queries | L4/L5 Low: job-keyed pipelines, resumeId on reassign |
| Spoofing internal service | Public `/agent/` proxy, no auth | Service token (constant-time), nginx route removed, port unpublished | Live host unverified; token is a shared secret |
| Token theft/replay | Stolen refresh token | Opaque hashed tokens, rotation, reuse detection revoking family | Web refresh token in localStorage (XSS); access token valid <=15 min after logout |
| Brute force / abuse | Login stuffing, AI cost abuse | Redis limiter per IP + per account, per-user AI limits, fail-closed auth | IPv6 /64 rotation, AI route coverage partial (L6), account lockout DoS accepted |
| Limiter bypass | X-Forwarded-For / X-Forwarded-Prefix spoof | Trusted-proxy rightmost-untrusted IP; path classification independent of forwarded headers; nginx clears headers | Needs correct proxy chain on VM (not verified) |
| Information disclosure | 500 echoing internals; diagnostics | Generic 400/500 bodies, admin-only diagnostics | `server.error.include-message=always` left on |
| Secret exposure | `.env` in git history (public repo) | None in code | **C1 open: rotate credentials** |
| Account enumeration | Login timing, register conflict message | Not changed | L7 Low |
| DoS on 1 vCPU VM | Heavy endpoints | Limits above | Capacity not load-tested |

Out of scope (later phases): async workflows, push, Android secure storage, deep links, Play policy items.
