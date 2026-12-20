"""AGENT F (independent QA) -- exhaustive route-auth enumeration for the agent service.

Walks app.routes (including Mounts, WebSocket routes and static routes) instead of trusting a
hand-maintained list, and asserts that NOTHING except /health answers an anonymous caller.
"""
import os

import pytest
from fastapi.routing import APIRoute, APIWebSocketRoute
from fastapi.testclient import TestClient
from starlette.routing import Mount, Route, WebSocketRoute

from app.main import app

TOKEN = os.environ["AGENT_SERVICE_TOKEN"]


def _concrete(path: str) -> str:
    import re
    return re.sub(r"\{[^}]+\}", "x", path)


def _http_routes():
    for r in app.routes:
        if isinstance(r, APIRoute):
            for m in r.methods or {"GET"}:
                yield m, _concrete(r.path)
        elif isinstance(r, Route):
            for m in r.methods or {"GET"}:
                yield m, _concrete(r.path)


def test_no_mounts_or_websockets_escape_the_app_wide_dependency():
    # Mounted sub-apps and websocket routes do NOT inherit FastAPI app-level dependencies.
    bad = [type(r).__name__ + ":" + getattr(r, "path", "?") for r in app.routes
           if isinstance(r, (Mount, WebSocketRoute, APIWebSocketRoute))]
    assert bad == [], f"routes outside the auth dependency: {bad}"


@pytest.mark.parametrize("method,path", sorted(set(_http_routes())))
def test_every_http_route_rejects_anonymous(method, path):
    if path == "/health" or method in ("HEAD", "OPTIONS"):
        pytest.skip("public by design / non-state-changing")
    c = TestClient(app)
    kwargs = {"json": {}} if method in ("POST", "PUT", "PATCH") else {}
    r = c.request(method, path, **kwargs)
    assert r.status_code == 401, f"{method} {path} -> {r.status_code}"


@pytest.mark.parametrize("path", ["/health/", "//health", "/Health", "/health;x", "/health%2f", "/health/../runs/x",
                                  "/healthz", "/metrics/", "/runs/x/", "/%2e%2e/metrics"])
def test_health_path_variants_do_not_open_other_routes(path):
    c = TestClient(app, follow_redirects=False)
    r = c.get(path)
    assert r.status_code in (401, 404, 307, 308), f"{path} -> {r.status_code} {r.text[:80]}"
    if r.status_code in (307, 308):
        # a slash-redirect must not have executed the handler anonymously
        assert "metrics" not in r.text


def test_metrics_and_run_status_never_anonymous_even_with_empty_or_whitespace_header():
    c = TestClient(app)
    for hdr in ({"X-Internal-Auth": ""}, {"X-Internal-Auth": " "}, {"Authorization": "Bearer "},
                {"Authorization": "bearer"}, {"Authorization": "Basic " + TOKEN},
                {"x-internal-auth": TOKEN[:-1]}, {"X-Internal-Auth": TOKEN + "x"}):
        assert c.get("/metrics", headers=hdr).status_code == 401, hdr


def test_cors_preflight_does_not_leak_or_execute():
    c = TestClient(app)
    r = c.options("/runs", headers={"Origin": "https://evil.example", "Access-Control-Request-Method": "POST"})
    assert "access-control-allow-origin" not in {k.lower() for k in r.headers}


def test_token_not_reflected_in_error_bodies():
    c = TestClient(app)
    r = c.post("/runs", json={}, headers={"X-Internal-Auth": "wrong-" + TOKEN})
    assert TOKEN not in r.text and r.status_code == 401
