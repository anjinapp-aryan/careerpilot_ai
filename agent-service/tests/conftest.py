"""Test bootstrap: supply the service-to-service token BEFORE app modules import.

app.main fails closed at import time without AGENT_SERVICE_TOKEN, so this must run
first (conftest is loaded before test modules). The token is a dummy test value.
"""
import os

TEST_TOKEN = "test-token-0123456789abcdef0123456789abcdef"
os.environ.setdefault("AGENT_SERVICE_TOKEN", TEST_TOKEN)
os.environ.setdefault("GEMINI_API_KEY", "dummy-test-key")
os.environ.pop("AGENT_SERVICE_AUTH_DISABLED", None)
