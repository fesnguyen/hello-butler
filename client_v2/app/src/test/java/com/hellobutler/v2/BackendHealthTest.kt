// Exercises the health request and response handling using a local HTTP server.

package com.hellobutler.v2

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

/** Verifies the connectivity screen's HTTP contract and retry behavior. */
class BackendHealthTest {
    /** Recovers on a second check after the backend responds with a failure. */
    @Test
    fun retriesAfterHttpFailure() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("""{"status":"ok"}"""))

            val backend = BackendHealth(server.url("/").toString())
            assertEquals(HealthResult.HttpError(503), backend.check())
            assertEquals(HealthResult.Connected, backend.check())
            assertEquals("/health", server.takeRequest().path)
        }
    }

    /** Rejects unhealthy status values and responses outside the JSON contract. */
    @Test
    fun rejectsUnexpectedResponses() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"status":"down"}"""))
            server.enqueue(MockResponse().setBody("not JSON"))

            val backend = BackendHealth(server.url("/").toString())
            assertEquals(HealthResult.InvalidResponse, backend.check())
            assertEquals(HealthResult.InvalidResponse, backend.check())
        }
    }

    /** Maps connection refusal to the result displayed when the backend is stopped. */
    @Test
    fun reportsUnreachableBackend() = runBlocking {
        val server = MockWebServer()
        server.start()
        val url = server.url("/").toString()
        server.shutdown()

        assertEquals(HealthResult.Unreachable, BackendHealth(url).check())
    }
}
