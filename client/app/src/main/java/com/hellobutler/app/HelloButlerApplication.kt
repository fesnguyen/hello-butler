// Keeps the session and its connectivity recovery alive across activity recreation.
package com.hellobutler.app

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Owns one main-thread session and connection observer for this application process. */
class HelloButlerApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var session: SessionManager
        private set

    internal val cleaning = MutableStateFlow(true)
    internal lateinit var butler: ButlerRepository
        private set

    /** Start restoration once and retry when Android reports an available default network. */
    override fun onCreate() {
        super.onCreate()
        Diagnostics.info(
            Diagnostics.SESSION_TAG,
            "app_init",
            "environment=${if (BuildConfig.DEBUG) "debug" else "release"} outcome=started",
        )
        session = SessionManager(this, scope)
        butler = ButlerRepository(
            this, session,
            Room.databaseBuilder(this, ButlerDatabase::class.java, "butler.db")
                .addMigrations(contextOutboxMigration, dailyEventsMigration)
                .build(),
        )
        session.onAccountCleared = { scope.launch { cleanRetiredAccounts() } }
        scope.launch { cleanRetiredAccounts() }
        scope.launch {
            var previous: AppState.Active? = null
            session.state.collect { state ->
                val active = state as? AppState.Active
                if (!cleaning.value && active != null && !active.offline &&
                    (previous?.generation != active.generation || previous?.offline == true)
                ) butler.schedule(active.profile.id)
                previous = active
            }
        }
        getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch {
                        butler.updateConnectivity()
                        session.reconnect()
                    }
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: android.net.NetworkCapabilities) {
                    scope.launch { butler.updateConnectivity() }
                }

                override fun onLost(network: Network) {
                    scope.launch { butler.updateConnectivity() }
                }
            },
        )
    }

    /** Complete recorded sign-outs before exposing any restored private cache. */
    private suspend fun cleanRetiredAccounts() {
        cleaning.value = true
        for (account in session.retiredAccounts()) {
            butler.clear(account)
            session.cleanupFinished(account)
        }
        cleaning.value = false
        val active = session.state.value as? AppState.Active
        if (active != null && !active.offline) butler.schedule(active.profile.id)
    }
}
