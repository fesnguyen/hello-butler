// Defines auth, profile and connectivity requests and their shared HTTP client.
package com.hellobutler.app

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT

/** Typed backend foundation responses used by the connectivity screen. */
@Serializable
data class HealthResponse(val status: String)

/** Confirms the database is ready for application traffic. */
@Serializable
data class ReadyResponse(val status: String)

/** Carries the email credentials used for registration or sign-in. */
@Serializable
data class EmailRequest(
    val email: String,
    val password: String,
)

/** Carries the ID proof returned by the Google picker. */
@Serializable
data class GoogleRequest(
    @SerialName("id_token") val idToken: String,
)

/** Carries the opaque credential used for rotation or sign-out. */
@Serializable
data class RefreshRequest(
    @SerialName("refresh_token") val refreshToken: String,
)

/** Returns the accepted name, account identity and profile version. */
@Serializable
data class ProfileResponse(
    val id: String,
    val email: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("profile_version") val profileVersion: Int,
)

/** Binds new session credentials to their accepted account and offline expiry. */
@Serializable
data class SessionResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("refresh_expires_at") val refreshExpiresAt: Long,
    val profile: ProfileResponse,
)

/** Writes a name only against the accepted version the user edited. */
@Serializable
data class ProfileUpdate(
    @SerialName("display_name") val displayName: String?,
    @SerialName("profile_version") val profileVersion: Int,
)

/** Binds the app’s connectivity, authentication and Settings calls to the backend. */
interface BackendApi {
    /** Check whether the development API process is responding. */
    @GET("health")
    suspend fun health(): HealthResponse

    /** Check whether the API can reach its migrated database. */
    @GET("ready")
    suspend fun ready(): ReadyResponse

    /** Create an email account and issue its first session. */
    @POST("auth/register")
    suspend fun register(@Body request: EmailRequest): SessionResponse

    /** Issue a new sign-in session after verifying email credentials. */
    @POST("auth/login")
    suspend fun login(@Body request: EmailRequest): SessionResponse

    /** Exchange Google proof for the verified account's session. */
    @POST("auth/google")
    suspend fun google(@Body request: GoogleRequest): SessionResponse

    /** Replace the active refresh credential and return its new expiry. */
    @POST("auth/refresh")
    suspend fun refresh(@Body request: RefreshRequest): SessionResponse

    /** Revoke the sign-in session represented by the supplied credential. */
    @POST("auth/logout")
    suspend fun logout(@Body request: RefreshRequest)

    /** Load the current account's accepted Settings values. */
    @GET("account/profile")
    suspend fun getProfile(@Header("Authorization") authorization: String): ProfileResponse

    /** Accept a display-name edit when its base version is current. */
    @PUT("account/profile")
    suspend fun updateProfile(
        @Header("Authorization") authorization: String,
        @Body request: ProfileUpdate,
    ): ProfileResponse
}

internal val backendJson = Json { ignoreUnknownKeys = true }

/** Reuse the same HTTP connection pool and JSON configuration across app features. */
internal val backendRetrofit: Retrofit by lazy {
    val client = OkHttpClient.Builder()
        .addInterceptor(RequestCorrelationInterceptor())
        .build()
    Retrofit.Builder()
        .baseUrl(BuildConfig.BACKEND_BASE_URL)
        .client(client)
        .addConverterFactory(backendJson.asConverterFactory("application/json".toMediaType()))
        .build()
}

internal val backendApi: BackendApi by lazy { backendRetrofit.create(BackendApi::class.java) }
