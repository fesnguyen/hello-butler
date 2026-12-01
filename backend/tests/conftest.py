"""Run HTTP integration tests against the same isolated account database."""

import os

import httpx
import pytest
import pytest_asyncio


@pytest_asyncio.fixture
async def client():
    """Run API scenarios only when the operator selects a separate test instance and role."""
    from app.main import app, database, settings

    test_port = os.environ.get("HELLO_BUTLER_AUTH_TEST_POSTGRES_PORT")
    if (
        settings.postgres_user != "hello_butler_test"
        or settings.postgres_host_port == 5433
        or str(settings.postgres_host_port) != test_port
    ):
        pytest.fail("Auth tests require an isolated hello_butler_test instance on a dedicated port")
    await database.engine.dispose()
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as test_client:
        yield test_client
    await database.engine.dispose()
