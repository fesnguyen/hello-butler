// Exercises private session transitions with controlled backend completion order.
package com.hellobutler.app

import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SessionManagerTest {
    @Test
    fun googlePickerBlocksCompetingSubmissionsUntilCancelled() = runTest {
        val manager = SessionManager(MemoryPreferences(), sessionScope(), TestApi())
        val selectedProof = CompletableDeferred<String?>()
        val picker = async { manager.google { selectedProof.await() } }
        runCurrent()
        assertEquals(AppState.Authenticating, manager.state.value)

        manager.login("another", "password")
        manager.register("another", "password")
        assertEquals(AppState.Authenticating, manager.state.value)

        selectedProof.complete(null)
        picker.await()
        assertEquals(AppState.SignedOut, manager.state.value)
        manager.login("another", "password")
        assertEquals("another", (manager.state.value as AppState.Active).profile.id)
    }

    @Test
    fun lateRefreshCannotUndoLogoutOrReplaceAccount() = runTest {
        val api = TestApi()
        val storage = MemoryPreferences()
        val sessions = sessionScope()
        val manager = SessionManager(storage, sessions, api)
        val refresh = CompletableDeferred<SessionResponse>()
        val refreshStarted = CompletableDeferred<Unit>()
        api.read = { throw httpError(401) }
        api.rotate = {
            refreshStarted.complete(Unit)
            refresh.await()
        }

        manager.login("a", "password")
        val pending = async { runCatching { manager.profile() } }
        refreshStarted.await()
        manager.logout()
        assertEquals(AppState.SignedOut, manager.state.value)
        refresh.complete(session("a", "late"))
        assertTrue(pending.await().exceptionOrNull() is CancellationException)
        assertEquals(AppState.SignedOut, manager.state.value)
        assertNull(storage.getString("refresh_token", null))

        val replacement = CompletableDeferred<SessionResponse>()
        val secondRefreshStarted = CompletableDeferred<Unit>()
        api.rotate = {
            secondRefreshStarted.complete(Unit)
            replacement.await()
        }
        manager.login("a", "password")
        val previousAccount = async { runCatching { manager.profile() } }
        secondRefreshStarted.await()
        manager.logout()
        manager.login("b", "password")
        replacement.complete(session("a", "other-late"))
        assertTrue(previousAccount.await().exceptionOrNull() is CancellationException)
        assertEquals("b", (manager.state.value as AppState.Active).profile.id)
        assertEquals("refresh-b-original", storage.getString("refresh_token", null))
    }

    @Test
    fun lateProfileReadWriteAndFailureCannotEscapeTheirAccount() = runTest {
        val api = TestApi()
        val storage = MemoryPreferences()
        val sessions = sessionScope()
        val manager = SessionManager(storage, sessions, api)
        manager.login("a", "password")
        val read = CompletableDeferred<ProfileResponse>()
        val failingRead = CompletableDeferred<ProfileResponse>()
        val write = CompletableDeferred<ProfileResponse>()
        var reads = 0
        var refreshes = 0
        api.read = { if (reads++ == 0) read.await() else failingRead.await() }
        api.save = { _, _ -> write.await() }
        api.rotate = { refreshes++; error("Stale request attempted refresh") }
        val pending = listOf(
            async { runCatching { manager.profile() } },
            async { runCatching { manager.profile() } },
            async { runCatching { manager.updateProfile(1, "Old draft") } },
        )
        runCurrent()

        manager.logout()
        write.complete(profile("a", 2))
        runCurrent()
        assertEquals(AppState.SignedOut, manager.state.value)
        manager.login("b", "password")
        read.complete(profile("a"))
        failingRead.completeExceptionally(httpError(401))
        pending.forEach { assertTrue(it.await().exceptionOrNull() is CancellationException) }
        assertEquals("b", (manager.state.value as AppState.Active).profile.id)
        assertEquals(0, refreshes)
    }

    @Test
    fun pendingContextReceiptCannotBeAppliedAfterAnAccountSwitch() = runTest {
        val manager = SessionManager(MemoryPreferences(), sessionScope(), TestApi())
        val started = CompletableDeferred<Unit>()
        val receipt = CompletableDeferred<ContextReceipt>()
        manager.login("a", "password")
        val first = manager.state.value as AppState.Active
        val pending = async {
            runCatching {
                manager.authenticated(first) {
                    started.complete(Unit)
                    receipt.await()
                }
            }
        }
        started.await()
        manager.logout()
        manager.login("b", "password")
        receipt.complete(ContextReceipt("accepted", record = ContextRecord("saved", 1, false)))

        assertTrue(pending.await().exceptionOrNull() is CancellationException)
        assertEquals("b", (manager.state.value as AppState.Active).profile.id)
    }

    @Test
    fun concurrentUnauthorizedRequestsUseOneInstalledReplacement() = runTest {
        val api = TestApi()
        val storage = MemoryPreferences()
        val sessions = sessionScope()
        val manager = SessionManager(storage, sessions, api)
        val replacement = CompletableDeferred<SessionResponse>()
        val credentials = mutableListOf<String>()
        var refreshes = 0
        api.rotate = { refreshes++; replacement.await() }
        api.read = { authorization ->
            credentials += authorization
            if (authorization.endsWith("original")) throw httpError(401)
            profile("a")
        }

        manager.login("a", "password")
        val first = async { manager.profile() }
        val second = async { manager.profile() }
        runCurrent()
        assertEquals(1, refreshes)
        replacement.complete(session("a", "replacement"))
        assertEquals(profile("a"), first.await())
        assertEquals(profile("a"), second.await())
        assertEquals(2, credentials.count { it == "Bearer access-a-replacement" })
        assertEquals("refresh-a-replacement", storage.getString("refresh_token", null))
    }

    @Test
    fun uncheckedSignInCanRotateButCannotRestoreAfterProcessDeath() = runTest {
        val api = TestApi()
        val storage = MemoryPreferences()
        val sessions = sessionScope()
        val manager = SessionManager(storage, sessions, api)
        api.rotate = { request ->
            assertEquals("refresh-a-original", request.refreshToken)
            session("a", "rotated")
        }
        api.read = { authorization ->
            if (authorization.endsWith("original")) throw httpError(401)
            profile("a")
        }

        manager.login("a", "password", remember = false)
        assertEquals(profile("a"), manager.profile())
        assertNull(storage.getString("refresh_token", null))
        assertNull(storage.getString("profile", null))

        val newProcess = SessionManager(storage, sessions, api)
        runCurrent()
        assertEquals(AppState.SignedOut, newProcess.state.value)
        assertEquals(setOf("a"), newProcess.retiredAccounts())
    }

    @Test
    fun offlineCacheSurvivesTemporaryFailureAndRecoversOrRevokes() = runTest {
        val api = TestApi()
        val storage = MemoryPreferences()
        val sessions = sessionScope()
        SessionManager(storage, sessions, api).login("a", "password", remember = true)

        api.rotate = { throw IOException("offline") }
        val restored = SessionManager(storage, sessions, api)
        runCurrent()
        assertTrue((restored.state.value as AppState.Active).offline)

        api.rotate = { throw httpError(503) }
        restored.reconnect()
        runCurrent()
        assertTrue((restored.state.value as AppState.Active).offline)
        assertEquals("refresh-a-original", storage.getString("refresh_token", null))

        api.rotate = { session("a", "recovered") }
        restored.reconnect()
        runCurrent()
        assertEquals(false, (restored.state.value as AppState.Active).offline)

        api.rotate = { throw httpError(401) }
        api.read = { throw httpError(401) }
        assertTrue(runCatching { restored.profile() }.exceptionOrNull() is CancellationException)
        assertEquals(AppState.SignedOut, restored.state.value)
        assertNull(storage.getString("refresh_token", null))
    }

    @Test
    fun offlineRestoreChecksOwnerAndExpiryAndSignOutClearsCache() = runTest {
        val api = TestApi()
        val storage = MemoryPreferences()
        val sessions = sessionScope()
        SessionManager(storage, sessions, api).login("a", "password")
        api.rotate = { throw IOException("offline") }
        api.revoke = { throw IOException("offline") }

        storage.edit().putString("account_id", "b").apply()
        val foreignCache = SessionManager(storage, sessions, api)
        runCurrent()
        assertEquals(AppState.RestoreUnavailable, foreignCache.state.value)

        storage.edit().putString("account_id", "a").putLong("refresh_expires_at", 1).apply()
        val expired = SessionManager(storage, sessions, api)
        runCurrent()
        assertEquals(AppState.SignedOut, expired.state.value)

        expired.login("a", "password")
        val offline = SessionManager(storage, sessions, api)
        runCurrent()
        assertTrue((offline.state.value as AppState.Active).offline)
        offline.logout()
        runCurrent()
        assertNull(storage.getString("profile", null))
        offline.login("b", "password")
        assertEquals("b", (offline.state.value as AppState.Active).profile.id)
    }

    /** Give session jobs the same failure isolation as the application process scope. */
    private fun TestScope.sessionScope(): CoroutineScope {
        val parent = backgroundScope.coroutineContext
        return CoroutineScope(parent + SupervisorJob(parent[Job]))
    }

    /** Supply only the endpoints the session tests exercise and control their completion. */
    private class TestApi : BackendApi {
        var read: suspend (String) -> ProfileResponse = { error("Unexpected profile request") }
        var save: suspend (String, ProfileUpdate) -> ProfileResponse = { _, _ ->
            error("Unexpected save")
        }
        var rotate: suspend (RefreshRequest) -> SessionResponse = { error("Unexpected refresh") }
        var revoke: suspend (RefreshRequest) -> Unit = {}

        override suspend fun health(): HealthResponse = error("Unexpected health check")
        override suspend fun ready(): ReadyResponse = error("Unexpected readiness check")
        override suspend fun register(request: EmailRequest) = session(request.email)
        override suspend fun login(request: EmailRequest) = session(request.email)
        override suspend fun google(request: GoogleRequest): SessionResponse =
            error("Unexpected Google request")
        override suspend fun refresh(request: RefreshRequest) = rotate(request)
        override suspend fun logout(request: RefreshRequest) = revoke(request)
        override suspend fun getProfile(authorization: String) = read(authorization)
        override suspend fun requestEmailChange(authorization: String, request: EmailChangeRequest) =
            error("Unexpected email verification")

        override suspend fun updateProfile(authorization: String, request: ProfileUpdate) =
            save(authorization, request)
    }

    /** Keep preference writes local to each test while exercising the manager's normal storage. */
    private class MemoryPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()
        override fun getAll() = values.toMap()
        override fun getString(key: String, defValue: String?) = values[key] as? String ?: defValue
        override fun getLong(key: String, defValue: Long) = values[key] as? Long ?: defValue
        override fun contains(key: String) = values.containsKey(key)
        override fun getStringSet(key: String, defValues: MutableSet<String>?) = unsupported()
        override fun getInt(key: String, defValue: Int) = unsupported()
        override fun getFloat(key: String, defValue: Float) = unsupported()
        override fun getBoolean(key: String, defValue: Boolean) = unsupported()
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = unsupported()
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = unsupported()

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val changes = values.toMutableMap()
            override fun putString(key: String, value: String?) = apply { changes[key] = value }
            override fun putLong(key: String, value: Long) = apply { changes[key] = value }
            override fun remove(key: String) = apply { changes.remove(key) }
            override fun clear() = apply { changes.clear() }
            override fun putStringSet(key: String, values: MutableSet<String>?) = unsupported()
            override fun putInt(key: String, value: Int) = unsupported()
            override fun putFloat(key: String, value: Float) = unsupported()
            override fun putBoolean(key: String, value: Boolean) = unsupported()
            override fun commit(): Boolean {
                values.clear()
                values.putAll(changes)
                return true
            }
            override fun apply() { commit() }
        }

        private fun unsupported(): Nothing = error("Unexpected preference operation")
    }

    private companion object {
        fun httpError(code: Int) = HttpException(Response.error<Any>(code, "".toResponseBody()))

        fun profile(id: String, version: Int = 1) =
            ProfileResponse(id, "$id@example.com", profileVersion = version)

        fun session(id: String, token: String = "original") = SessionResponse(
            "access-$id-$token",
            "refresh-$id-$token",
            System.currentTimeMillis() / 1000 + 3600,
            profile(id),
        )
    }
}
