package com.hellobutler.app

import kotlinx.serialization.Serializable
import retrofit2.http.GET

/** Typed backend foundation responses used by the connectivity screen. */
@Serializable
data class HealthResponse(val status: String)

@Serializable
data class ReadyResponse(val status: String)

interface BackendApi {
    @GET("health")
    suspend fun health(): HealthResponse

    @GET("ready")
    suspend fun ready(): ReadyResponse
}
