// Calls the V2 health endpoint and interprets its response for the connectivity screen.

package com.hellobutler.v2

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.GET
import java.io.IOException

/** Represents an outcome of a single connectivity check. */
internal sealed interface HealthResult {
    data object Connected : HealthResult
    data object Unreachable : HealthResult
    data object InvalidResponse : HealthResult
    data object InvalidUrl : HealthResult
    data class HttpError(val code: Int) : HealthResult
}

/** Checks the configured backend on demand and allows repeated attempts with the same client. */
internal class BackendHealth(baseUrl: String) {
    private val api = try {
        val json = Json { ignoreUnknownKeys = true }
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .validateEagerly(true)
            .build()
            .create(HealthApi::class.java)
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Treats HTTP 200 with status "ok" as a successful connection. */
    suspend fun check(): HealthResult {
        val healthApi = api ?: return HealthResult.InvalidUrl
        return try {
            val response = healthApi.health()
            response.errorBody()?.close()
            when {
                !response.isSuccessful -> HealthResult.HttpError(response.code())
                response.code() == 200 && response.body()?.status == "ok" -> HealthResult.Connected
                else -> HealthResult.InvalidResponse
            }
        } catch (_: SerializationException) {
            HealthResult.InvalidResponse
        } catch (_: IOException) {
            HealthResult.Unreachable
        }
    }
}

/** Decodes the backend's liveness status. */
@Serializable
internal data class HealthResponse(val status: String)

/** Defines the HTTP request Retrofit makes when asked to verify the backend. */
internal interface HealthApi {
    /** Fetches the health response so callers can inspect both the HTTP status and body. */
    @GET("health")
    suspend fun health(): Response<HealthResponse>
}
