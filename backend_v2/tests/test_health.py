"""Verify startup and the API contract used by the V2 Android client."""

import unittest

from httpx import ASGITransport, AsyncClient

from app.main import app


class HealthTest(unittest.IsolatedAsyncioTestCase):
    """Exercise the foundation's public HTTP endpoints."""

    async def asyncSetUp(self) -> None:
        """Start the application and send requests through its ASGI entry point."""
        await self.enterAsyncContext(app.router.lifespan_context(app))
        self.client = await self.enterAsyncContext(
            AsyncClient(transport=ASGITransport(app=app), base_url="http://testserver")
        )

    async def test_health_returns_expected_response(self) -> None:
        """Confirm the client receives the liveness response without a running database."""
        response = await self.client.get("/health")

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json(), {"status": "ok"})

    async def test_swagger_is_available(self) -> None:
        """Confirm Swagger and its published schema expose the health route."""
        swagger = await self.client.get("/docs")
        schema = await self.client.get("/openapi.json")

        self.assertEqual(swagger.status_code, 200)
        self.assertIn("/health", schema.json()["paths"])
