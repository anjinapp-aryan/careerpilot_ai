# Agent C notes (agent-service / client / compose)

Scope: service-to-service auth for agent-service. Full write-up: `../AGENT_SERVICE_SECURITY.md`.

Files: `agent-service/app/{security,config,main}.py`, `agent-service/tests/{conftest,test_service_auth}.py` (+ 3 existing test files send the header), `backend/.../agent/AgentServiceWebClientFactory.java`, `AgentServiceClient`, `skillgap/SkillGapAgentServiceClient`, `application.yml` (new `agent.service.token` block after `agent-service:`), `WorkflowRuntimeConfigurationTest` (constructor), `AgentServiceAuthHeaderTest`, `docker-compose.yml`, `docker-compose.local.yml`, `careerpilot.env.example`.

Decisions / things to know:
- Header `X-Internal-Auth`; also accepts Bearer. App-wide dependency (new routes fail closed); `/health` exempt and minimal.
- Constructor signatures of the two Java clients changed (extra factory arg); no other callers exist.
- Property key is `agent.service.token` (as instructed) although the sibling block is `agent-service.*`.
- Backend fails startup in `prod` profile without a >=32 char token.
- agent-service host port removed from base compose (not just loopback); local overlay re-adds loopback. `deployment/nginx/*` untouched (Agent E).
- Ownership checks in `WorkflowService` already sufficient; no change. Possible follow-up: return 404 instead of 403 on foreign thread ids.
- Repo tracks `__pycache__/*.pyc` files; running pytest dirties them - they were reverted and not committed.
- Env pitfall: Python `open()` on Windows defaulted to cp1252 and corrupted application.yml once; redone with utf-8.
