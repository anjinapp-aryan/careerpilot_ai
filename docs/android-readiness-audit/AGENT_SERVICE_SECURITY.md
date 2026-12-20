# Agent-service security (Phase 1 hardening)

## Findings reproduced against source (before this change)
| Finding | Evidence |
|---|---|
| agent-service had **no authentication** on any route (`/runs`, `/runs/resume`, `/runs/{id}`, `/skill-gap/runs`, `/workflows/{id}/runs`, `/metrics`) | `agent-service/app/main.py`, routers had no dependency |
| `/docs`, `/openapi.json` enabled; `/health` leaked provider/model names | FastAPI defaults; `health()` |
| Compose published `127.0.0.1:8088` and the repo's Nginx proxied a public `/agent/` location to it | `docker-compose.yml`, `deployment/nginx/careerpilot.conf` (Agent E removes the location) |
| Java clients sent no credential | `AgentServiceClient`, `SkillGapAgentServiceClient` (the only two WebClients calling agent-service; `LangGraphWorkflowExecutor` goes through `AgentServiceClient`) |

## What changed (repo configuration - verified)
- **FastAPI** (`agent-service/app/security.py`): app-wide dependency `require_internal_auth` (so any future route is protected by default). Header `X-Internal-Auth` (or `Authorization: Bearer`), `hmac.compare_digest`, generic `401 {"detail":"Unauthorized"}` for missing/invalid. Only `/health` is public and now returns just `{"status":"ok"}`. Token never logged.
- **Fail closed**: `app.main` import raises unless `AGENT_SERVICE_TOKEN` is >= 32 chars, or `AGENT_SERVICE_AUTH_DISABLED=true` (logged as a warning; **never set in production**).
- **Docs off**: `/docs`, `/redoc`, `/openapi.json` return 404 unless `AGENT_SERVICE_DOCS_ENABLED=true` (dev only; those routes are then unauthenticated).
- **Java**: `AgentServiceWebClientFactory` is the single builder of agent-service WebClients; it adds `X-Internal-Auth` from `agent.service.token` (`AGENT_SERVICE_TOKEN`). With the `prod` profile and a blank/short (<32) token the **backend fails to start** (chosen over a log-only warning: a prod backend that can only receive 401s would fail on the first workflow run, long after deploy). Non-prod logs a warning so local dev against an auth-disabled agent-service still works.
- **Network**: `docker-compose.yml` no longer publishes agent-service at all (backend uses `http://agent-service:8088` on the compose network; `deployment/verify.sh` uses `docker exec`). `docker-compose.local.yml` adds `127.0.0.1:8088:8088` for local debugging. Verified with `docker compose config`: base file has no 8088 `published`, overlay has `127.0.0.1:8088`.
- Other published ports seen in `docker-compose.yml` (unchanged): backend `127.0.0.1:8080`, frontend `127.0.0.1:5173`, redis/minio none. All loopback or internal.

## Workflow ownership review (Java)
- `WorkflowService.start`: resume ownership checked (`resume.userId == userId`); **no client-supplied `thread_id` is ever forwarded** - the payload has no thread id, agent-service generates a UUID (`req.thread_id or uuid4`), and `StartWorkflowRequest` has no such field.
- `resume()` and `get()` load the run by `threadId` and throw `SecurityException` unless `run.userId == userId` **before** calling agent-service. Workflow ids from other users therefore cannot be resumed/read via the Java API.
- No gap requiring a code change. Observations (not changed): mismatch returns 403 (via `SecurityException`) while unknown id returns 404, which lets an authenticated user distinguish "exists but not mine" from "does not exist" for a 36-char random UUID (low risk; unifying to 404 is a possible follow-up). agent-service itself still trusts any caller holding the token (`/runs/{id}` has no user check) - acceptable only because the token is held solely by the backend.

## Test results
- pytest (venv outside repo): **127 passed** = 102 pre-existing (fixtures now supply token via `tests/conftest.py` + header on `TestClient`) + 25 new in `tests/test_service_auth.py` (401 missing/wrong on every router, bearer form, correct token reaches handler (422), `/health` public & minimal, docs 404, startup refuses with no/short token, dev opt-out starts).
- Java: `AgentServiceAuthHeaderTest` (5: header sent on all 4 `AgentServiceClient` calls and the skill-gap client against a local HTTP server; token never in logs; no header when blank outside prod; prod fails startup with blank/short token) + `WorkflowRuntimeConfigurationTest`, `LangGraphWorkflowExecutorTest`, `DefaultWorkflowRuntimeTest`, `SkillGapWorkflowServiceTest`: 37 tests, 0 failures.
- Direct-access check (local uvicorn, dummy token): `/health` 200 `{"status":"ok"}`; `/metrics`, `/runs/x`, `/skill-gap/runs` without header 401; wrong token 401; correct token `/metrics` 200; `/docs`, `/openapi.json` 404; token absent from server log.

## NOT verified (live host)
Nothing was run against the production VM. Not verified: that the host Nginx has had `/agent/` removed (Agent E), that no other process exposes 8088, actual `docker ps` port bindings on the VM, and the live token rollout.

## Deployment instructions
1. Generate: `openssl rand -hex 32` (64 hex chars). Do not reuse JWT_SECRET.
2. Put `AGENT_SERVICE_TOKEN=<value>` in the single env file (`/etc/careerpilot/careerpilot.env`, symlinked as `.env`); `docker-compose.yml` feeds that file to **both** backend and agent-service, so one edit sets both. Confirm `AGENT_SERVICE_AUTH_DISABLED` and `AGENT_SERVICE_DOCS_ENABLED` are absent.
3. Deploy both images together (`docker compose up -d --build agent-service backend`); backend and agent-service must restart at the same time with the same value. Order: if agent-service starts first the backend will receive 401 only until it is up with the token.
4. Verify on the VM: `docker compose ps` shows no host port for agent-service; `docker exec <backend> wget -qO- http://agent-service:8088/metrics` -> 401; `deployment/verify.sh`; run one workflow from the UI.
5. Rotate: change the value in the env file and recreate both containers.

## Rollback
Revert the deploy (previous images + previous compose). Quick mitigation without a rebuild is **not** recommended; if essential and temporary, set `AGENT_SERVICE_AUTH_DISABLED=true` on agent-service only while keeping it unpublished (network isolation then remains the only control), and remove it as soon as the token is fixed. Restoring the old compose also re-publishes 127.0.0.1:8088 (loopback only).
