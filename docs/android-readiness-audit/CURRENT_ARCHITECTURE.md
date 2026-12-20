# Current Architecture (verified against source)

Audit date: 2026-12-20. Scope: read-only audit. Detail and file:line evidence live in the six workstream reports in this directory.

## Verified topology

```
Browser
  |  HTTPS
  v
Vercel (React 18 + Vite + TS SPA)            VITE_API_BASE_URL compiled in at build time
  |  HTTPS, Bearer JWT (localStorage), SSE via fetch+ReadableStream
  v
Oracle Cloud VM (1 vCPU ARM64, 5.5 GiB)  -- nginx (deployment/nginx/careerpilot.conf)
  |   /api/  -> 127.0.0.1:8080  Spring Boot backend (301 endpoints, 63 controllers)
  |   /agent/-> 127.0.0.1:8088  FastAPI agent-service (no authentication)
  |   /      -> 127.0.0.1:5173  frontend container
  |   (repo nginx file is HTTP-only; the 443/TLS block is certbot-managed on the VM and NOT in the repo)
  v
Spring Boot backend
  +-- Neon serverless PostgreSQL + pgvector (external, not in compose)
  +-- Redis (compose; on classpath, no verified session/cache use)
  +-- MinIO (compose; resumes proxied through backend, no presigned URLs)
  +-- AiGatewayService -> NVIDIA (DeepSeek/Qwen...), SambaNova, Groq, OpenRouter, Gemini
  +-- AgentServiceClient (WebClient, 120 s timeout) -> FastAPI agent-service
                                   +-- LangGraph (9 nodes, 2 templates), PostgresSaver checkpoints in the same Neon DB
                                   +-- Python AI gateway (multi-provider failover)
```

## Key verified facts

| Area | Fact | Evidence |
|---|---|---|
| Auth | Stateless HS-signed JWT, 60 min, `/api/auth/login` and `/register` only; no refresh, logout, reset | `AuthController.java:28,35`, `application.yml:657-660` |
| Roles | Every registrant gets `OWNER`; admin controllers accept OWNER/ADMIN | `AuthService.java:67`, `AdminStatsController.java:34` |
| Public surface | 74 unauthenticated endpoints incl. `/api/enterprise/**`, `/api/company-discovery/**`, 57 diagnostics GETs | `SecurityConfig.java:61-73` |
| Workflows | `POST /api/workflows/run` and `/resume` block one request thread for the whole agent call; row written after return | `WorkflowService.java:110-112` |
| Copilot | POST + SSE, 180 s timeout, no heartbeat/event ids/resume; full answer persisted server-side | `CopilotController.java:34` |
| Files | Upload 10 MB, no type validation; download of optimized versions only; proxied | `ResumeController.java:39-70` |
| Web client | Token in localStorage; any 401 logs out | `frontend/src/lib/api.ts:26-38` |
| Tests | backend 3291/3295 pass (4 Testcontainers errors, Docker not running); frontend 119/119; agent-service 102/102 | see PHASE_0_FINAL_AUDIT_REPORT.md |

## Not verified

Live production TLS, HTTP/2, nginx as deployed, which feature flags the VM sets, MinIO bucket policy. Three passive HTTPS probes of the public host returned no HTTP response during the audit.

## Drift from CLAUDE.md

CLAUDE.md says the LangGraph graph has 8 nodes and Python has a single Gemini provider; source shows 9 nodes with two templates and a multi-provider gateway. CLAUDE.md also describes rate limiting and audit logging as unwired; code now exists behind flags that default to off.
