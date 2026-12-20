# AI / Agent Layer: Android Compatibility Audit

Scope: can an Android client use all current AI functionality through the existing Spring Boot backend, without duplicating agents? Audit only. No existing file was modified, nothing was committed or deployed. CLAUDE.md was used for orientation and every claim below was re-checked in source. Where I could not confirm something it is marked NOT VERIFIED.

## 1. Executive summary

**Verdict: yes in principle, with blockers. Android never needs to talk to the agent-service or duplicate any agent.** All Python agents sit behind `WorkflowService` and `AgentServiceClient`, and Android would use the same REST and SSE endpoints as the web app. The current contract was designed for a desktop browser on a stable connection, though. Three things are not mobile-safe today:

1. **Workflow start and resume are long synchronous HTTP calls.** There is no 202-and-poll pattern, and a timeout leaves the backend and the agent-service out of sync.
2. **The Copilot SSE stream is a POST with no heartbeat, no event ids and no resume.** A dropped or backgrounded connection loses the live stream. The final answer is still saved server-side, but Android can only find it by re-fetching the conversation.
3. **There is no push channel.** The human-approval pause is the main point where a user leaves the app. There is no FCM, no device-token table and no notification service.

An Android client could be built against the current API, but a reliable experience needs the backend changes in section 6.

## 2. VERIFIED FACTS

### 2.1 Agent service endpoints (`agent-service/app/main.py`)

| Endpoint | Where | Behaviour |
|---|---|---|
| `GET /health` | `main.py:219` | Liveness. |
| `GET /metrics` | `main.py:224` | Rate-limiter counters. The router in `main.py` is the only route set that exposes them. |
| `POST /runs` | `main.py:247-364` | Plain `def`. Runs `graph.invoke(...)` to completion or to the approval interrupt before returning. Request and response models are at `main.py:93-117`. |
| `POST /runs/resume` | `main.py:367-455` | Guards on checkpoint state: 503 if the store is unreadable, 404 if the thread is unknown, 409 if `"human_approval"` is not in `snapshot.next` (`:393-403`). It then calls `update_state` followed by `invoke(None)`. |
| `GET /runs/{thread_id}` | `main.py:458-471` | Reads the checkpoint. |
| `POST /skill-gap/runs` | `skillgap/router.py:71` | Dedicated endpoint, synchronous. |
| `GET /workflows`, `POST /workflows/{id}/runs` | `dispatcher/router.py:47,52` | Generic dispatcher, synchronous. |

- **CLAUDE.md is stale on the graph.** `graph.py:197-249` builds **9 nodes**, not 8, and two templates. `resume_export` is the extra node. `workflow_type` selects `full_career` or `resume_optimization`. Full career runs resume_intelligence → job_discovery → ats_optimization → interview_prep → career_strategy → salary_intelligence → human_approval → application_tracking. Resume optimization runs resume_intelligence → ats_optimization → human_approval → resume_export.
- **No endpoint in the agent-service checks authentication.** I found no auth code in `main.py`. Only CORS is configured (`main.py:63-69`). This is acceptable only because the service is reached server-to-server, so Android must never be given a route to it. Nginx exposes `/agent/` publicly (`deployment/nginx/careerpilot.conf:~88-98`). Per its own comment that is for diagnostics, but it proxies the whole FastAPI app. See risk R6.

### 2.2 Checkpointing and human approval

- `PostgresSaver` is built on a `ConnectionPool` (`graph.py:161-194`) and the graph is compiled with it (`graph.py:252-254`). Run state lives in Postgres keyed by `thread_id`, so it survives agent restarts.
- `human_approval_node` raises `NodeInterrupt` until `human_decision` is `approved` or `rejected` (`agents/human_approval.py`). The conditional edge `_route_after_approval` goes to `application_tracking`, to `resume_export`, or to `END` on rejection (`graph.py:59-79,238-246`).
- **Resume is device-independent.** Checkpoint state is keyed by `thread_id` and the backend row is keyed by user. `WorkflowService.get` and `.resume` check only `userId` ownership (`WorkflowService.java:167-171,239-243`). No device or session binding exists. A different Android device or the web can therefore resume the same run, provided it holds a valid JWT for the same user.
- **Double guard confirmed.** The Java guard is at `WorkflowService.java:179-182`. It maps a non-INTERRUPTED derived status to `IllegalStateException`, which `GlobalExceptionHandler` turns into 409. The Python guard is at `main.py:393-403`. `AgentServiceClient` maps the agent's 409 to the same exception (`AgentServiceClient.java:~105-109`).

### 2.3 Sync vs async execution, timeouts

- `POST /api/workflows/run` blocks one Tomcat thread for the whole run. The chain is `WorkflowController.start` (`WorkflowController.java:20-23`) → `WorkflowService.start` (`@Transactional`, `WorkflowService.java:77-113`) → `agent.startRun` → `.timeout(readTimeout).block()` (`AgentServiceClient.java:~38-40`). There is no `@Async`, no job queue and no 202.
- `resume` has the same shape (`WorkflowService.java:167-188`, `AgentServiceClient.java:~97-100`).
- **Timeouts stack unevenly:**

| Hop | Value | Source |
|---|---|---|
| Backend to agent-service read timeout | 120 s | `application.yml:651-654` |
| Nginx `proxy_read_timeout` / `proxy_send_timeout` | 180 s | `deployment/nginx/careerpilot.conf:~76-77` |
| Frontend axios timeout | 60 s | `frontend/src/lib/api.ts:17` |
| Tomcat threads | max 20, accept-count 20 | `application.yml:106-111` |
| Agent-side AI timeout | 15 s per provider (per `workflow_ai_gateway.py` docstring; NOT VERIFIED in code) | `agent-service/app/workflow_ai_gateway.py:1-20` |

  A full run makes 6 to 8 sequential LLM calls. I did not measure real durations. NOT VERIFIED. The 120 s read timeout is a design ceiling the code itself treats as plausible, and the nginx comment says "30-90s" (`careerpilot.conf:~71-72`). The frontend's 60 s axios timeout is already shorter than that, which suggests the web client has the same exposure.
- **Orphaned-run hazard (verified by reading, not reproduced).** Because `start` persists the `WorkflowRun` only *after* `startRun` returns (`WorkflowService.java:110-112`), a backend timeout or an Android disconnect gives no row and no `thread_id`. The Python handler is a sync `def` that FastAPI runs in a worker thread. I found nothing that cancels it when the HTTP caller disappears, so I expect it to run to its checkpoint. That is a reasoned inference and NOT VERIFIED at runtime. The result is a checkpointed run in Postgres that no backend row points to.
- **Resume desync hazard.** If `resumeRun` times out after the agent advanced, the DB row still says INTERRUPTED (`mergeResponse` at `WorkflowService.java:266` never runs). A retry then passes the Java guard, the agent returns 409, and the user sees a conflict on a run that actually finished. `AgentServiceClient.getRun` exists (`:~123-128`) but **has no callers** (grep over `backend/src/main/java` found none), so nothing reconciles the DB with the checkpoint.
- **Another status quirk.** `GET /runs/{id}` reports `interrupted` whenever `snapshot.next` is non-empty (`main.py:470`). A node that failed is also left in `next`, as the comment at `main.py:308-315` itself notes for `/runs`. This is only reachable through the unused `getRun`, so it is latent, but it would mislabel failures if reconciliation were added naively.

### 2.4 Backend workflow API and polling viability

- `WorkflowController` (`/api/workflows`) exposes `POST /run`, `POST /{threadId}/resume`, `GET /{threadId}` and `GET /` (`WorkflowController.java:20-42`). It returns `WorkflowRunResponse`, not the entity.
- `GET /{threadId}` reads the Postgres row, not the agent. It is cheap and polling-safe, and ownership is checked.
- **But polling has nothing useful to poll.** The row is written only after the agent call returns, so a run is never visible while it executes. `deriveDisplayStatus` can produce RUNNING (`WorkflowService.java:590`), but a RUNNING row only appears if the agent returns a status other than the four mapped ones (`mapStatus`, `WorkflowService.java:345-353`). Polling is therefore useful today only to *re-read a finished or interrupted run*, for example after the app was killed, if the client kept the `threadId` or lists via `GET /api/workflows` (`findTop20ByUserIdOrderByCreatedAtDesc`).
- Per-stage progress (`agent_execution` telemetry) is written into state only at the end. NOT VERIFIED that it is ever exposed mid-run, and by construction the row does not exist mid-run.
- The frontend does not poll workflows either. A grep of `refetchInterval` found it only on admin and submission panels, not on workflow pages.

### 2.5 Copilot SSE (`CopilotController.java`, `CopilotService.java`)

- `POST /api/copilot/stream` returns a `SseEmitter` with a **180 s** timeout (`CopilotController.java:35,47`). `onTimeout` just calls `complete()` (`:85`).
- Events: `meta` (conversationId, sources), repeated `delta` ({text}), terminal `done` (conversationId, sources, provider) or `error` (`:61-82`).
- **No heartbeat or comment frames, no `id:` fields, no `Last-Event-ID` handling.** A grep for heartbeat/keepalive/ping in both files found nothing. Nginx has `proxy_buffering off` (`careerpilot.conf:~81`), so streaming works. A silent model (reasoning models, tool calls) can sit idle until proxies or carrier NAT drop it.
- The transport is POST, not GET, so the browser's native `EventSource` cannot be used. The web client uses `fetch` and a `ReadableStream` reader (`frontend/src/lib/copilotStream.ts:36,56-75`). Android needs an OkHttp-style streaming reader, or an SSE library that supports POST.
- **Behaviour when the client drops mid-stream:** `send()` swallows `IOException`/`IllegalStateException` (`CopilotController.java:105-111`). The `Flux` subscription is never disposed on disconnect, because the `Disposable` from `subscribe` is discarded and no `onCompletion`/`onError` hook is registered. The model call therefore continues. `CopilotService` accumulates tokens and `persistAssistantAsync` writes the assistant message on complete or on error (`CopilotService.java:211-221,301-311`). The user message is stored before streaming (`:121`). **Consequence for mobile:** a dropped connection loses nothing server-side, because the full answer is saved. It also keeps burning AI quota for an abandoned request. The client gets the answer by calling `GET /api/copilot/conversations/{id}/messages` (`CopilotController.java:94`) once reconnected. The `conversationId` arrives in the first `meta` event, so a client that never received `meta` cannot know which conversation to re-read except via `GET /conversations`.
- **No resume semantic.** There is no way to continue a partially delivered stream. The only recovery is to refetch the persisted message.
- Failure fallback message is injected into the stream on provider error (`CopilotService.java:215-219`). `done` reports the serving provider name.
- The capability and MCP path (`copilot.capability.integration.enabled`) collapses a matched turn into a single chunk (`CopilotService.java:245-275`), so for those turns "streaming" is effectively one big delta after a long silent wait.

### 2.6 AI provider abstraction

- **Java:** `AiGatewayService` fails over across a configured provider order with health tracking and quota detection. This matches CLAUDE.md. I did not re-read its internals in this audit beyond confirming `AiMetrics` is hand-rolled in-memory `AtomicLong` counters (`ai/AiMetrics.java:17-22`). Counters reset on restart.
- **Python:** CLAUDE.md says the agent-service has a single rate-limited Gemini provider. **That is outdated.** `agent-service/app/workflow_ai_gateway.py:1-20` documents a multi-provider failover gateway (DeepSeek on NVIDIA, Gemini, Groq Llama, NVIDIA Qwen) and `config.py:13` still defaults `ai_provider` to `gemini`. Which path the 9 graph agents use was not traced in full, so which gateway serves each node is NOT VERIFIED. Python and Java failover are separate implementations with separate health state. None of this is visible to Android, since provider choice is server-side.
- Response formats: workflow responses are JSON (`WorkflowRunResponse`, `Map<String,Object>` state), the Copilot is SSE with JSON `data` payloads. Both are language-neutral and mobile-parseable. State blobs are large free-form maps. See R7.

### 2.7 Token usage and cost tracking

- `usage_records` has an entity and repository but **no code writes to it**. The only reference outside `domain/` and `repo/` is a `count()` in `story/api/StoryDiagnosticsController.java:76`. CLAUDE.md's "unused" claim is correct.
- `cost_usd` is initialised to `0.0` in the run input (`main.py:264`) and I found no code that updates it. So the field is always 0 as far as I could verify.
- Java-side counters are in memory only. There is no per-user quota, per-user cost, or rate limiting (`security.rate-limit.*` is unread per CLAUDE.md, NOT re-verified). Android would add no new exposure, but an abandoned Copilot stream still consumes provider calls (see 2.5).

### 2.8 Dark-flagged AI features

Verified examples: Skill Gap needs `skillgap.workflow.enabled` (default false) and throws `IllegalStateException`, which maps to 409, when off (`SkillGapWorkflowService.java:54`, check around `:73`). `SkillGapController` is at `/api/skill-gap/{missionId}/run|latest|history` (`api/SkillGapController.java:20-45`). `/run` is synchronous and persists after the call returns, the same shape as workflows. CLAUDE.md lists many more dark flags (capability engine, MCP, intent, planner, agent, career context, production intelligence, browser automation). I did not individually re-verify each flag's default. Android must treat these endpoints as possibly absent or disabled. Several of them answer 200 with `enabled:false` (career timeline) while others answer 409 or 404. See R8.

### 2.9 Auth on mobile

- Access token TTL is **60 minutes**, and `refresh_tokens` is provisioned but there is no refresh endpoint. `AuthController` has only `/register` and `/login` (`AuthController.java:28,35`, `application.yml` jwt block). On mobile this means re-login every hour, or storing credentials, which is poor practice. A long Copilot or workflow session can also cross the expiry.

### 2.10 Tests

Executed in a throwaway venv under the scratchpad (nothing installed globally, nothing inside the repo), with a dummy `GEMINI_API_KEY` environment variable:

- `pytest -q -p no:cacheprovider` in `agent-service/`: **102 passed, 0 failed, 0 skipped**, 44 warnings, about 2 s.
- The warnings are `@pytest.mark.asyncio` applied to non-async tests in `tests/test_rate_limiter.py`. They are cosmetic.
- These tests cover the rate limiter, the skill-gap graph and router, the dispatcher and the shared agent helper. **They do not exercise `/runs`, `/runs/resume`, checkpointing against a real Postgres, timeouts or disconnect behaviour.** Backend `mvn test` was not run (out of scope and Java 25/Maven were not checked).
- `git status` after the run showed no changes to tracked files.

## 3. Answers to the specific questions

**Which workflows need polling vs streaming?**
- *Streaming (SSE):* only the Copilot.
- *Polling (needed, not currently workable):* the 8/9-node career workflow (`/api/workflows/run`), resume optimization (same endpoint, `workflow_type=resume_optimization`) and Skill Gap. These are all single long blocking calls today. They must become start-then-poll, because for the run duration there is nothing server-side to poll.
- *Short request/response:* `GET /api/workflows/{id}`, `GET /api/workflows`, resume's decision call (once it is made fast or async), Copilot conversation reads.

**Can interrupted workflows resume from a new device or session?** Yes at the data level. The checkpoint and DB row are keyed by `thread_id` and user, with no device binding (2.2). The new device needs the `threadId` or it lists `GET /api/workflows`, and its token must be valid. Caveat: if the previous resume call timed out mid-flight, the run may already be complete in the agent while the DB still says INTERRUPTED, giving a stuck 409 (2.3).

**Are mobile network interruptions handled?** No. Nothing is designed for them:
- Workflow start or resume drop gives a possible orphaned run and no `thread_id` returned (2.3).
- Copilot drop gives no reconnect and no replay. The answer is persisted, so it is recoverable by refetching messages (2.5).
- No idempotency key exists on `POST /run`. A client retry after a timeout will start a second full run. `StartRunRequest` accepts an optional `thread_id` (`main.py:101`), but the backend does not pass one (`WorkflowService.java:98-107`), so it cannot serve as an idempotency key today.

**Are results persisted?** Mostly yes. Workflow state and scores are stored in `workflow_runs` including the approval audit fields. The Copilot user and assistant messages are stored. Skill Gap results are stored in `skill_gap_analysis` per CLAUDE.md (table not independently inspected). Exceptions: a workflow that times out before the agent returns is not persisted on the backend (2.3), and a Copilot turn that errors persists a partial answer plus the apology text (`CopilotService.java:215-219`).

**Are the APIs mobile-friendly?** Partly. JSON, JWT bearer, DTO responses and UUID ids are fine. Not fine: blocking long calls, a 60-minute token with no refresh, no heartbeat or resume on SSE, `/runs` state as a large untyped map, and no pagination on `GET /api/workflows` (fixed top 20). No API versioning or push registration.

## 4. ASSUMPTIONS

- Android would use the same REST and SSE endpoints and the same JWT as the web client, behind the same nginx.
- The Oracle VM hosts one backend, so a single JVM serves all Android users. Tomcat's 20 threads (`application.yml:107-108`) are therefore the real concurrency ceiling for blocking workflow calls. Real run durations are unmeasured.
- The FastAPI worker keeps running a sync handler after the caller disconnects. This is standard FastAPI/uvicorn behaviour for sync endpoints but was not tested here.
- Provider quotas (Gemini, NVIDIA, SambaNova) are shared across all users, so a mobile launch increases exposure to the 429 failover paths.

## 5. Risks and blockers

| # | Severity | Item |
|---|---|---|
| R1 | **Blocker** | Workflow start and resume are blocking calls of up to 120 s, with a 60 s web client timeout and 180 s at nginx. Mobile radios, Doze and app backgrounding will cut them routinely. |
| R2 | **Blocker** | A cut `POST /run` yields no `thread_id`, no row and a possibly still-running agent, and a retry starts a duplicate run. No idempotency key. |
| R3 | **Blocker** | No push notifications. Human approval is a long wait by design, and nothing can tell the user a run is ready. |
| R4 | High | Resume timeout leaves DB INTERRUPTED while the agent has advanced. No reconcile path (`getRun` unused). |
| R5 | High | Copilot SSE has no heartbeat, event ids or resume. Backgrounded app loses the stream. |
| R6 | High (security) | Nginx proxies `/agent/` to the unauthenticated FastAPI app, so `POST /agent/runs` and `/agent/runs/resume` are reachable from the internet by anyone who guesses a `thread_id`. I did not test this against the live host. Confirm and lock down before any mobile launch. |
| R7 | Medium | State blobs are large untyped maps. Mobile needs a trimmed summary DTO. |
| R8 | Medium | Dark-flag endpoints disagree on how they say "disabled" (200 with flag, 409, 404). Android needs a capability discovery endpoint. |
| R9 | Medium | 60-minute JWT with no refresh. |
| R10 | Low | Abandoned Copilot streams keep consuming AI quota. Tokens, cost and usage are not tracked (`usage_records` unused, `cost_usd` always 0). |

## 6. RECOMMENDATIONS

Ordered by priority. None of these were implemented.

1. **Async workflow start (202 + poll).** Make `POST /api/workflows/run` create a `WorkflowRun` row with status RUNNING and `thread_id` first, run the agent call on a bounded executor (the repo already uses this pattern for resume tailoring), and return `202 Accepted` with the id. `GET /api/workflows/{id}` then becomes a real status poll. Do the same for `/resume` and for Skill Gap. Mind the `@Transactional` boundary: do not hold a DB transaction across the agent call, and follow CLAUDE.md's warning about `REQUIRES_NEW` races by committing the row before dispatching.
2. **Idempotency.** Accept a client-generated `Idempotency-Key` (or client-supplied run id) on start and resume. The backend can pass it to the agent as `thread_id`, which the agent already accepts.
3. **Reconciliation.** Use the existing `AgentServiceClient.getRun` in a status refresh and a scheduled sweep for RUNNING or INTERRUPTED rows. Map failed-node states to ERROR, not INTERRUPTED (see the `main.py:470` quirk).
4. **Push notifications.** Add device-token registration (a new table and endpoint) and FCM sends on state transitions to INTERRUPTED, COMPLETED and ERROR. This does need a design decision. The earlier Kafka removal notes say not to add infrastructure without a consumer. A direct FCM sender called from `WorkflowService` avoids a broker.
5. **SSE hardening.** Send a comment or `ping` event every 15 to 20 s. Add `id:` to events and a `GET /api/copilot/conversations/{id}/messages?after=...` or a "turn status" endpoint so Android can recover. Register `emitter.onCompletion`/`onError` and dispose the subscription so abandoned requests stop spending quota, or deliberately keep them and document it. Consider a mobile-friendly non-streaming mode.
6. **Mobile summary DTO.** Return a compact status and result summary (status, stage timeline, scores, error list) with the large state fetched on demand.
7. **Auth.** Implement the refresh endpoint against the existing `refresh_tokens` table before Android ships.
8. **Capability endpoint.** One authenticated `GET` that reports which AI features are enabled so the app can hide or show them.
9. **Lock down `/agent/` at nginx** (R6), and confirm on the live host.
10. **Observability.** Start writing `usage_records` and populate `cost_usd`, so mobile adoption can be priced.
11. **Documentation drift.** Update CLAUDE.md (9 nodes and two templates, Python multi-provider gateway).

## 7. NOT VERIFIED

- Real wall-clock duration of a full workflow run, and Copilot time-to-first-token, on the production VM.
- Whether uvicorn really keeps executing the sync handler after client disconnect.
- Whether `/agent/` is actually reachable on the live host.
- Which AI gateway each of the 9 Python agents uses at runtime.
- Java `AiGatewayService` failover behaviour (taken from CLAUDE.md, not re-read).
- Backend JUnit suite (not run).
- Whether the frontend retries or reconnects Copilot streams anywhere outside `copilotStream.ts`. I only saw the lines noted above and no reconnect logic there.
