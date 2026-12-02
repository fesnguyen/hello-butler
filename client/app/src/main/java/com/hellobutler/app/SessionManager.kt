// Owns account identity, encrypted credentials and the lifetime of authenticated requests.
package com.hellobutler.app

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.MainThread
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import java.io.IOException
import java.util.UUID

/** Determines whether the app may show private content and which sign-in owns it. */
sealed interface AppState {
    data object Restoring : AppState
    data object SignedOut : AppState
    data object Authenticating : AppState
    data object RestoreUnavailable : AppState
    data class Active(val profile: ProfileResponse, val generation: String, val offline: Boolean) :
        AppState
}

/** Coordinates all account work on the main thread for the life of the application. */
@MainThread
class SessionManager internal constructor(
    private val securePreferences: SharedPreferences,
    private val scope: CoroutineScope,
    private val api: BackendApi,
) {
    /** Connect the process session to Keystore-backed storage and the app's backend. */
    constructor(context: Context, scope: CoroutineScope) :
        this(encryptedSessionPreferences(context), scope, backendApi)

    private data class Owner(val generation: String, val accountId: String?)
    private var owner = Owner(UUID.randomUUID().toString(), null)
    internal var onAccountCleared: (() -> Unit)? = null
    private var accessToken: String? = null
    private var refreshToken = securePreferences.getString(KEY_REFRESH_TOKEN, null)
    private var refreshExpiry = securePreferences.getLong(KEY_REFRESH_EXPIRY, 0)
    private var rememberSession = refreshToken != null
    private var refreshInFlight: Deferred<String>? = null
    private var expiryJob: Job? = null
    private val _state = MutableStateFlow<AppState>(AppState.Restoring)
    val state = _state.asStateFlow()

    init {
        val accountId = securePreferences.getString(KEY_ACCOUNT_ID, null)
        owner = owner.copy(accountId = accountId?.takeIf { it.isNotBlank() })
        if (owner.accountId == null || refreshToken.isNullOrBlank()) {
            Diagnostics.info(Diagnostics.SESSION_TAG, "session_restore", "outcome=signed_out")
            clearSession()
        } else {
            Diagnostics.info(Diagnostics.SESSION_TAG, "session_restore", "outcome=queued account_id=${Diagnostics.validateUuid(accountId)}")
            reconnect()
        }
    }

    /** Revalidate an offline or unresolved session when connectivity returns or the user retries. */
    fun reconnect() {
        val current = _state.value
        if (current is AppState.Active && !current.offline) return
        if (refreshInFlight != null || owner.accountId == null) return
        val original = owner
        scope.launch {
            val started = System.nanoTime()
            try {
                refresh(original, accessToken)
                Diagnostics.info(
                    Diagnostics.SESSION_TAG,
                    "session_refresh",
                    "duration_ms=${java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)} outcome=succeeded",
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (original == owner && _state.value == AppState.Restoring) {
                    _state.value = AppState.RestoreUnavailable
                }
                if (error !is IOException && error !is HttpException) {
                    Diagnostics.warning(
                        Diagnostics.SESSION_TAG,
                        "session_revalidation_failed",
                        "phase=restore exception_type=${error.javaClass.simpleName} outcome=failed",
                    )
                }
            }
        }
    }

    /** Create the email account and open its private session. */
    suspend fun register(email: String, password: String) = authenticate(remember = true) {
        api.register(EmailRequest(email.trim(), password))
    }

    /** Open a private session with existing email credentials. */
    suspend fun login(email: String, password: String, remember: Boolean = true) = authenticate(remember) {
        api.login(EmailRequest(email.trim(), password))
    }

    /** Reserve the auth session through Google selection and exchange a selected proof. */
    suspend fun google(remember: Boolean = true, pickIdToken: suspend () -> String?) = authenticate(remember) {
        pickIdToken()?.let { api.google(GoogleRequest(it)) }
    }

    /** Load the accepted Settings profile using the captured account's credential. */
    suspend fun profile(): ProfileResponse = useProfile { api.getProfile(it) }

    /** Write editable fields against the version the user reviewed. */
    suspend fun updateProfile(
        profileVersion: Int,
        displayName: String?,
        timezone: String? = null,
        aboutMe: String? = null,
        email: String? = null,
        emailChangeCode: String? = null,
    ): ProfileResponse = useProfile {
        api.updateProfile(it, ProfileUpdate(displayName, profileVersion, timezone, aboutMe, email, emailChangeCode))
    }

    /** Deliver a mailbox challenge using the active account's session and reauthentication proof. */
    suspend fun requestEmailChange(request: EmailChangeRequest) {
        val active = state.value as? AppState.Active
            ?: throw CancellationException("Account session ended")
        authenticated(active) { api.requestEmailChange(it, request) }
    }

    /** Hide private data now and let the application finish best-effort server revocation. */
    fun logout() {
        val token = refreshToken
        clearSession()
        if (token != null) scope.launch {
            try {
                api.logout(RefreshRequest(token))
            } catch (_: IOException) {
                // Offline sign-out is local even when server revocation cannot be confirmed.
            } catch (error: HttpException) {
                Diagnostics.warning(
                    Diagnostics.SESSION_TAG,
                    "server_signout_failed",
                    "phase=revocation status=${error.code()} outcome=local_signed_out",
                )
            }
        }
    }

    /** Gate auth submissions and install credentials only for the attempt still in charge. */
    private suspend fun authenticate(remember: Boolean, submit: suspend () -> SessionResponse?) {
        if (_state.value != AppState.SignedOut) return
        val original = Owner(UUID.randomUUID().toString(), null)
        owner = original
        _state.value = AppState.Authenticating
        try {
            val session = submit()
            requireOwner(original)
            if (session == null) {
                clearSession()
            } else {
                rememberSession = remember
                installSession(session)
            }
        } catch (error: Exception) {
            requireOwner(original)
            clearSession()
            throw error
        }
    }

    /** Retry one unauthorized request, then apply only current-account profile results. */
    private suspend fun useProfile(
        request: suspend (authorization: String) -> ProfileResponse,
    ): ProfileResponse {
        val active = state.value as? AppState.Active
            ?: throw CancellationException("Account session ended")
        val profile = authenticated(active, request)
        check(profile.id == active.profile.id) { "Profile account mismatch" }
        publishProfile(profile)
        return profile
    }

    /** Reject local operations after sign-out or when a newer sign-in owns the screen. */
    internal fun requireActive(active: AppState.Active) =
        requireOwner(Owner(active.generation, active.profile.id))

    /** Share credential rotation and validate ownership of account API results. */
    internal suspend fun <T> authenticated(
        active: AppState.Active,
        request: suspend (String) -> T,
    ): T {
        val original = Owner(active.generation, active.profile.id)
        requireOwner(original)
        try {
            val token = accessToken ?: refresh(original, rejectedToken = null)
            requireOwner(original)
            val result = try {
                request("Bearer $token")
            } catch (error: HttpException) {
                requireOwner(original)
                if (error.code() != 401) throw error
                val replacement = refresh(original, rejectedToken = token)
                requireOwner(original)
                request("Bearer $replacement")
            }
            requireOwner(original)
            return result
        } catch (error: Exception) {
            requireOwner(original)
            throw error
        }
    }

    /** Share rotation and credential installation across callers of the same active session. */
    private suspend fun refresh(original: Owner, rejectedToken: String?): String {
        // 1. Reject stale callers before inspecting or reusing the current credential.
        requireOwner(original)
        accessToken?.takeIf { it != rejectedToken }?.let { return it }
        refreshInFlight?.let { return it.await().also { requireOwner(original) } }
        val token = checkNotNull(refreshToken) { "No active refresh credential" }

        // 2. Keep rotation alive when a screen leaves while the server is replacing its token.
        val refresh = scope.async(start = CoroutineStart.LAZY) {
            try {
                val response = api.refresh(RefreshRequest(token))
                requireOwner(original)
                check(response.profile.id == original.accountId) { "Refresh account mismatch" }
                installSession(response)
                response.accessToken
            } catch (error: Exception) {
                // 3. Only the original session may lose access or fall back to its cache.
                requireOwner(original)
                when {
                    error is CancellationException -> throw error
                    error is HttpException && error.code() == 401 -> clearSession()
                    error is IOException || (error is HttpException && error.code() in 500..599) ->
                        enterOffline(original)
                }
                throw error
            } finally {
                if (original == owner) refreshInFlight = null
            }
        }
        refreshInFlight = refresh
        return refresh.await().also { requireOwner(original) }
    }

    /** Expose cached private data only while the server-issued lifetime and ownership match. */
    private fun enterOffline(original: Owner) {
        accessToken = null
        val expiry = refreshExpiry
        val profile = ((_state.value as? AppState.Active)?.profile ?: readCachedProfile())
            ?.takeIf { it.id == original.accountId }
        when {
            expiry != 0L && expiry <= nowSeconds() -> clearSession()
            expiry > nowSeconds() && profile != null -> {
                _state.value = AppState.Active(profile, original.generation, offline = true)
                scheduleExpiry(expiry)
            }
            else -> _state.value = AppState.RestoreUnavailable
        }
    }

    /** Commit credential, owner and profile together after successful authentication or rotation. */
    private fun installSession(session: SessionResponse) {
        check(session.refreshExpiresAt > nowSeconds()) { "Invalid refresh session expiry" }
        val profile = latestProfile(session.profile)
        refreshToken = session.refreshToken
        refreshExpiry = session.refreshExpiresAt
        // A temporary sign-in leaves only the account ID needed to clear its cache on restart.
        if (rememberSession || owner.accountId == null) {
            val edit = securePreferences.edit().putString(KEY_ACCOUNT_ID, profile.id)
            if (rememberSession) {
                edit.putString(KEY_REFRESH_TOKEN, session.refreshToken)
                    .putLong(KEY_REFRESH_EXPIRY, session.refreshExpiresAt)
                    .putString(KEY_PROFILE, backendJson.encodeToString(ProfileResponse.serializer(), profile))
            }
            edit.apply()
        }
        owner = owner.copy(accountId = profile.id)
        accessToken = session.accessToken
        _state.value = AppState.Active(profile, owner.generation, offline = false)
        scheduleExpiry(session.refreshExpiresAt)
    }

    /** Publish a profile without rolling the cache back past a more recent accepted version. */
    private fun publishProfile(response: ProfileResponse) {
        val profile = latestProfile(response)
        if (rememberSession) {
            securePreferences.edit()
                .putString(KEY_PROFILE, backendJson.encodeToString(ProfileResponse.serializer(), profile))
                .apply()
        }
        _state.value = AppState.Active(profile, owner.generation, offline = accessToken == null)
    }

    /** Prefer the newest accepted profile when reads and saves finish out of order. */
    private fun latestProfile(profile: ProfileResponse): ProfileResponse =
        (_state.value as? AppState.Active)?.profile?.takeIf {
            it.id == profile.id && it.profileVersion > profile.profileVersion
        } ?: profile

    /** Close private screens even if the app stays open while the refresh session expires. */
    private fun scheduleExpiry(expiry: Long) {
        expiryJob?.cancel()
        val original = owner
        expiryJob = scope.launch {
            while (nowSeconds() < expiry) delay((expiry - nowSeconds()).coerceIn(1, 60) * 1000)
            if (original == owner) clearSession()
        }
    }

    /** Find cleanup still owed when Android stops the process during sign-out. */
    internal fun retiredAccounts(): Set<String> =
        securePreferences.getString(KEY_RETIRED_ACCOUNTS, null).orEmpty()
            .split(',').filter { it.isNotEmpty() }.toSet()

    /** Clear the sign-out marker after Room and private recordings have been removed. */
    internal fun cleanupFinished(account: String) {
        securePreferences.edit()
            .putString(KEY_RETIRED_ACCOUNTS, (retiredAccounts() - account).joinToString(","))
            .apply()
    }

    /** Invalidate prior operations before removing credentials and the cached profile. */
    private fun clearSession() {
        val previousAccount = owner.accountId
        owner = Owner(UUID.randomUUID().toString(), null)
        accessToken = null
        refreshToken = null
        refreshExpiry = 0
        rememberSession = false
        refreshInFlight = null
        expiryJob?.cancel()
        expiryJob = null
        securePreferences.edit()
            .putString(
                KEY_RETIRED_ACCOUNTS,
                (retiredAccounts() + listOfNotNull(previousAccount)).joinToString(","),
            )
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_ACCOUNT_ID)
            .remove(KEY_REFRESH_EXPIRY)
            .remove(KEY_PROFILE)
            .apply()
        _state.value = AppState.SignedOut
        if (previousAccount != null) onAccountCleared?.invoke()
    }

    /** Cancel late operations before they can inspect or mutate a different session. */
    private fun requireOwner(original: Owner) {
        if (original != owner) throw CancellationException("Account session ended")
    }

    /** Load the cached profile without treating unreadable records as authentication. */
    private fun readCachedProfile(): ProfileResponse? {
        val cached = securePreferences.getString(KEY_PROFILE, null) ?: return null
        return try {
            backendJson.decodeFromString(ProfileResponse.serializer(), cached)
        } catch (_: SerializationException) {
            null
        }
    }

    private fun nowSeconds(): Long = System.currentTimeMillis() / 1000

    private companion object {
        const val TAG = "ButlerSession"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        const val KEY_ACCOUNT_ID = "account_id"
        const val KEY_RETIRED_ACCOUNTS = "retired_accounts"
        const val KEY_REFRESH_EXPIRY = "refresh_expires_at"
        const val KEY_PROFILE = "profile"
    }
}

/** Open the encrypted credential store shared by private session operations. */
private fun encryptedSessionPreferences(context: Context): SharedPreferences =
    EncryptedSharedPreferences.create(
        context,
        "hello_butler_secure_session",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
