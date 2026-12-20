"""Service-to-service authentication for the agent service.

The agent service has no user concept; it trusts the Spring Boot backend, which
authenticates users and enforces ownership. This module makes that trust explicit:
every route except a minimal ``/health`` requires a pre-shared secret
(``AGENT_SERVICE_TOKEN``) in the ``X-Internal-Auth`` header (``Authorization: Bearer``
is also accepted). Comparison is constant-time. The token is never logged.
"""
from __future__ import annotations

import hmac
import logging

from fastapi import HTTPException, Request

from .config import settings

log = logging.getLogger("careerpilot.agent.security")

MIN_TOKEN_LENGTH = 32
HEADER_NAME = "X-Internal-Auth"
# Only these paths may be called without credentials. Keep this list tiny.
PUBLIC_PATHS = frozenset({"/health"})


def validate_auth_config() -> None:
    """Fail closed at startup. Raises RuntimeError if auth is neither configured nor
    explicitly (and loudly) disabled for local development."""
    if settings.agent_service_auth_disabled:
        log.warning(
            "AGENT_SERVICE_AUTH_DISABLED=true: agent-service authentication is OFF. "
            "This must NEVER be set in production."
        )
        return
    token = settings.agent_service_token or ""
    if len(token) < MIN_TOKEN_LENGTH:
        raise RuntimeError(
            f"AGENT_SERVICE_TOKEN must be set to at least {MIN_TOKEN_LENGTH} characters "
            "(or set AGENT_SERVICE_AUTH_DISABLED=true for local development only)."
        )


def _presented_token(request: Request) -> str:
    value = request.headers.get(HEADER_NAME)
    if value:
        return value
    authz = request.headers.get("Authorization", "")
    if authz[:7].lower() == "bearer ":
        return authz[7:].strip()
    return ""


async def require_internal_auth(request: Request) -> None:
    """FastAPI dependency applied app-wide (fails closed for any newly added route)."""
    if settings.agent_service_auth_disabled:
        return
    if request.url.path in PUBLIC_PATHS:
        return
    expected = (settings.agent_service_token or "").encode("utf-8")
    presented = _presented_token(request).encode("utf-8")
    if not expected or not hmac.compare_digest(presented, expected):
        # Generic body on purpose: do not reveal whether the header was missing or wrong.
        raise HTTPException(status_code=401, detail="Unauthorized")
