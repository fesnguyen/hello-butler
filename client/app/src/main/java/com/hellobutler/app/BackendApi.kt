package com.hellobutler.app

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Body

/** Typed backend foundation responses used by the connectivity screen. */
@Serializable
data class HealthResponse(val status: String)

@Serializable
data class ReadyResponse(val status: String)

@Serializable
data class EmailRequest(
    val email: String,
    val password: String,
)

@Serializable
data class LoginRequest(
    val email: String,
    val password: String,
)

@Serializable
data class GoogleRequest(
    @SerialName("id_token") val idToken: String,
)

@Serializable
data class RefreshRequest(
    @SerialName("refresh_token") val refreshToken: String,
)

@Serializable
data class ProfileResponse(
    val id: String,
    val email: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("profile_version") val profileVersion: Int,
)

@Serializable
data class SessionResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("token_type") val tokenType: String,
    val profile: ProfileResponse,
)

@Serializable
data class ProfileUpdate(
    @SerialName("display_name") val displayName: String?,
    @SerialName("profile_version") val profileVersion: Int,
)

interface BackendApi {
    @GET("health")
    suspend fun health(): HealthResponse

    @GET("ready")
    suspend fun ready(): ReadyResponse

    @POST("auth/register")
    suspend fun register(@Body request: EmailRequest): SessionResponse

    @POST("auth/login")
    suspend fun login(@Body request: LoginRequest): SessionResponse

    @POST("auth/google")
    suspend fun google(@Body request: GoogleRequest): SessionResponse

    @POST("auth/refresh")
    suspend fun refresh(@Body request: RefreshRequest): SessionResponse

    @POST("auth/logout")
    suspend fun logout(@Body request: RefreshRequest)

    @GET("account/profile")
    suspend fun getProfile(@Header("Authorization") authorization: String): ProfileResponse

    @PUT("account/profile")
    suspend fun updateProfile(
        @Header("Authorization") authorization: String,
        @Body request: ProfileUpdate,
    ): ProfileResponse
}
