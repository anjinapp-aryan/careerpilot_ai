# Proposed Dual-Platform Architecture

This is a PROPOSAL, not current state. The backend remains the single shared control plane; no second backend and no duplicated business logic.

```
Web React SPA (Vercel)          Android app (Capacitor shell around the same React build — recommended)
        \                              /
         \   HTTPS + Bearer access token (+ refresh token, new)
          v                           v
        nginx on Oracle VM  (TLS config committed to repo; SSE-safe; /agent/ NOT public)
                       |
                       v
        Shared Spring Boot APIs  (/api, versioned or min-app-version header)
           |  new: /auth/refresh, /auth/logout, /auth/password reset, DELETE /account,
           |       POST /devices (FCM token), GET /app/config (min version),
           |       202+poll workflow start/status, SSE heartbeat + event ids
           +---- PostgreSQL (Neon) + pgvector
           +---- Redis
           +---- MinIO (still proxied through backend)
           +---- Python FastAPI (internal network only; shared-secret or mTLS from backend)
                     +---- LangGraph agents
                     +---- AI model providers
        FCM (outbound push from backend) ---> Android
```

## What changes vs. today

1. Auth: add refresh-token rotation (use the existing, unused `refresh_tokens` table), logout/revocation, password reset, account deletion.
2. Authorization: stop registering users as `OWNER`; close the unauthenticated write endpoints; stop binding JPA entities on POST.
3. Workflows: add an asynchronous start (202 + status poll, idempotency key) so mobile network drops do not orphan runs.
4. Notifications: device-token registration and an FCM sender fired on workflow INTERRUPTED (human approval) and other state changes.
5. Streaming: heartbeat comments and event ids on Copilot SSE; client refetches the saved message after a drop.
6. Edge: commit the real TLS nginx config; stop proxying `/agent/` publicly.
7. Capacitor-only: absolute `VITE_API_BASE_URL` for the mobile build; add the WebView origin to `security.cors.allowed-origins`; native file save for downloads; secure token storage plugin.

## What does not change

Neon, Redis, MinIO, the Oracle VM, the LangGraph agent graph, the AI gateway, and the web frontend functionality. A native Kotlin client would use exactly the same backend changes; only the client layer differs.
