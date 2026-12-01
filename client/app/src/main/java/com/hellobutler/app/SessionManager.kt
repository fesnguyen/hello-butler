package com.hellobutler.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException

sealed interface AppState {
    data object Restoring : AppState
    data object SignedOut : AppState
    data object Authenticating : AppState
    data class SignedIn(val profile: ProfileResponse) : AppState
    data class Offline(val profile: ProfileResponse) : AppState
}

/** Owns the one active account session and account-scoped private state. */
class SessionManager(context: Context) {
    private val appContext = context.applicationContext
    private val masterKey = MasterKey.Builder(appContext)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    private val securePreferences = EncryptedSharedPreferences.create(
        appContext,
        "hello_butler_secure_session",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
    private val json = Json { ignoreUnknownKeys = true }
    private val api: BackendApi = createApi()
    private val refreshMutex = Mutex()
    private var accessToken: String? = null
    private var sessionGeneration = 0L

    private val _state = MutableStateFlow<AppState>(AppState.Restoring)
    val state: StateFlow<AppState> = _state.asStateFlow()

    init {
        restore()
    }

    fun restore() {
        val refreshToken = securePreferences.getString(KEY_REFRESH_TOKEN, null)
        val profile = readCachedProfile()
        if (refreshToken == null) {
            sessionGeneration++
            _state.value = AppState.SignedOut
            return
        }

        _state.value = AppState.Restoring
        sessionGeneration++
        val generation = sessionGeneration
        kotlinx.coroutines.MainScope().launch {
            try {
                val refreshed = refresh(refreshToken)
                if (generation != sessionGeneration) return@launch
                installSession(refreshed, generation)
            } catch (error: HttpException) {
                if (generation == sessionGeneration) {
                    if (error.code() == 401) clearSession()
                    else if (profile != null) _state.value = AppState.Offline(profile)
                    else _state.value = AppState.SignedOut
                }
            } catch (_: IOException) {
                if (generation == sessionGeneration && profile != null) {
                    _state.value = AppState.Offline(profile)
                } else if (generation == sessionGeneration) {
                    _state.value = AppState.SignedOut
                }
            }
        }
    }

    suspend fun register(email: String, password: String) {
        submitRegistration(AppState.Authenticating) {
            api.register(EmailRequest(email.trim().lowercase(), password))
        }
    }

    suspend fun login(email: String, password: String) {
        submitAuthentication(AppState.Authenticating) {
            api.login(LoginRequest(email.trim().lowercase(), password))
        }
    }

    suspend fun google(idToken: String) {
        submitAuthentication(AppState.Authenticating) {
            api.google(GoogleRequest(idToken))
        }
    }

    suspend fun profile(): ProfileResponse {
        val token = accessToken ?: throw IOException("No active access session")
        val profile = try {
            api.getProfile("Bearer $token")
        } catch (error: HttpException) {
            if (error.code() != 401) throw error
            val replacement = refreshCurrentSession(token) ?: throw error
            api.getProfile("Bearer $replacement")
        }
        if (_state.value is AppState.SignedIn || _state.value is AppState.Offline) {
            cacheProfile(profile)
            _state.value = AppState.SignedIn(profile)
        }
        return profile
    }

    suspend fun updateProfile(profileVersion: Int, displayName: String?): ProfileResponse {
        val token = accessToken ?: throw IOException("No active access session")
        val request = ProfileUpdate(displayName?.trim()?.ifBlank { null }, profileVersion)
        val profile = try {
            api.updateProfile("Bearer $token", request)
        } catch (error: HttpException) {
            if (error.code() != 401) throw error
            val replacement = refreshCurrentSession(token) ?: throw error
            api.updateProfile("Bearer $replacement", request)
        }
        cacheProfile(profile)
        _state.value = AppState.SignedIn(profile)
        return profile
    }

    suspend fun logout() {
        val refreshToken = securePreferences.getString(KEY_REFRESH_TOKEN, null)
        sessionGeneration++
        accessToken = null
        clearStoredSession()
        _state.value = AppState.SignedOut
        if (refreshToken != null) {
            try {
                api.logout(RefreshRequest(refreshToken))
            } catch (_: Exception) {
                // Local sign-out succeeds even when server revocation cannot be confirmed.
            }
        }
    }

    suspend fun refresh(refreshToken: String): SessionResponse {
        return refreshMutex.withLock {
            val currentRefreshToken =
                securePreferences.getString(KEY_REFRESH_TOKEN, null) ?: refreshToken
            api.refresh(RefreshRequest(currentRefreshToken))
        }
    }

    private suspend fun refreshCurrentSession(oldAccessToken: String): String? {
        return refreshMutex.withLock {
            if (accessToken != null && accessToken != oldAccessToken) {
                accessToken
            } else {
                val refreshToken =
                    securePreferences.getString(KEY_REFRESH_TOKEN, null) ?: return@withLock null
                try {
                    val refreshed = api.refresh(RefreshRequest(refreshToken))
                    installSession(refreshed, sessionGeneration)
                    refreshed.accessToken
                } catch (_: Exception) {
                    clearSession()
                    null
                }
            }
        }
    }

    private suspend fun submitRegistration(
        pendingState: AppState,
        submit: suspend () -> SessionResponse,
    ) {
        _state.value = pendingState
        val generation = ++sessionGeneration
        try {
            val session = submit()
            if (generation == sessionGeneration) installSession(session, generation)
        } catch (error: Exception) {
            if (generation == sessionGeneration) _state.value = AppState.SignedOut
            throw error
        }
    }

    private suspend fun submitAuthentication(
        pendingState: AppState,
        submit: suspend () -> SessionResponse,
    ) {
        _state.value = pendingState
        val generation = ++sessionGeneration
        try {
            val session = submit()
            if (generation == sessionGeneration) installSession(session, generation)
        } catch (error: Exception) {
            if (generation == sessionGeneration) _state.value = AppState.SignedOut
            throw error
        }
    }

    private fun installSession(session: SessionResponse, generation: Long) {
        if (generation != sessionGeneration) return
        accessToken = session.accessToken
        securePreferences.edit()
            .putString(KEY_REFRESH_TOKEN, session.refreshToken)
            .putString(KEY_ACCOUNT_ID, session.profile.id)
            .apply()
        cacheProfile(session.profile)
        _state.value = AppState.SignedIn(session.profile)
    }

    private fun clearSession() {
        accessToken = null
        clearStoredSession()
        _state.value = AppState.SignedOut
    }

    private fun clearStoredSession() {
        securePreferences.edit()
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_ACCOUNT_ID)
            .remove(KEY_PROFILE)
            .apply()
    }

    private fun cacheProfile(profile: ProfileResponse) {
        securePreferences.edit()
            .putString(KEY_PROFILE, json.encodeToString(profile))
            .apply()
    }

    private fun readCachedProfile(): ProfileResponse? {
        val value = securePreferences.getString(KEY_PROFILE, null) ?: return null
        return try {
            json.decodeFromString<ProfileResponse>(value)
        } catch (_: Exception) {
            null
        }
    }

    private fun createApi(): BackendApi {
        val retrofit = Retrofit.Builder()
            .baseUrl(BuildConfig.BACKEND_BASE_URL)
            .client(OkHttpClient.Builder().build())
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        return retrofit.create(BackendApi::class.java)
    }

    companion object {
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_ACCOUNT_ID = "account_id"
        private const val KEY_PROFILE = "profile"
    }
}
