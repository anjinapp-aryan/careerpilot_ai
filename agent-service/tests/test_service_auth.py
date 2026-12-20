"""Service-to-service authentication (Phase 1 hardening)."""
import importlib
import os
import subprocess
import sys
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app.main import app

TOKEN = os.environ["AGENT_SERVICE_TOKEN"]
AGENT_DIR = Path(__file__).resolve().parent.parent

PROTECTED = [
    ("get", "/metrics"),
    ("get", "/runs/some-thread"),
    ("get", "/workflows"),
    ("post", "/runs"),
    ("post", "/runs/resume"),
    ("post", "/skill-gap/runs"),
    ("post", "/workflows/SKILL_GAP_INTELLIGENCE_V1/runs"),
]


@pytest.fixture
def anon():
    return TestClient(app)


@pytest.mark.parametrize("method,path", PROTECTED)
def test_missing_credential_is_401(anon, method, path):
    r = getattr(anon, method)(path, **({"json": {}} if method == "post" else {}))
    assert r.status_code == 401
    assert r.json() == {"detail": "Unauthorized"}


@pytest.mark.parametrize("method,path", PROTECTED)
def test_wrong_token_is_401(anon, method, path):
    r = getattr(anon, method)(path, headers={"X-Internal-Auth": "x" * 40},
                              **({"json": {}} if method == "post" else {}))
    assert r.status_code == 401
    assert TOKEN not in r.text


def test_wrong_bearer_is_401(anon):
    assert anon.get("/metrics", headers={"Authorization": "Bearer nope"}).status_code == 401


def test_correct_header_succeeds(anon):
    assert anon.get("/metrics", headers={"X-Internal-Auth": TOKEN}).status_code == 200


def test_correct_bearer_succeeds(anon):
    assert anon.get("/metrics", headers={"Authorization": f"Bearer {TOKEN}"}).status_code == 200


def test_authenticated_request_reaches_validation(anon):
    # Auth passes -> body validation (422) rather than 401.
    r = anon.post("/runs", json={}, headers={"X-Internal-Auth": TOKEN})
    assert r.status_code == 422


def test_health_is_public_and_minimal(anon):
    r = anon.get("/health")
    assert r.status_code == 200
    assert r.json() == {"status": "ok"}


@pytest.mark.parametrize("path", ["/docs", "/redoc", "/openapi.json"])
def test_docs_disabled_by_default(anon, path):
    assert anon.get(path).status_code in (401, 404)
    assert anon.get(path, headers={"X-Internal-Auth": TOKEN}).status_code == 404


def _import_main(env_overrides):
    env = {k: v for k, v in os.environ.items()
           if k not in ("AGENT_SERVICE_TOKEN", "AGENT_SERVICE_AUTH_DISABLED")}
    env.update(env_overrides)
    env["PYTHONPATH"] = str(AGENT_DIR)
    return subprocess.run(
        [sys.executable, "-c", "import app.main"],
        cwd=AGENT_DIR, env=env, capture_output=True, text=True, timeout=120,
    )


def test_startup_refuses_without_token():
    res = _import_main({"GEMINI_API_KEY": "dummy"})
    assert res.returncode != 0
    assert "AGENT_SERVICE_TOKEN" in res.stderr


def test_startup_refuses_short_token():
    res = _import_main({"GEMINI_API_KEY": "dummy", "AGENT_SERVICE_TOKEN": "short"})
    assert res.returncode != 0


def test_startup_allows_explicit_dev_opt_out():
    res = _import_main({"GEMINI_API_KEY": "dummy", "AGENT_SERVICE_AUTH_DISABLED": "true"})
    assert res.returncode == 0, res.stderr
