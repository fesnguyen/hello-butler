// Keeps the session and its connectivity recovery alive across activity recreation.
package com.hellobutler.app

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Owns one main-thread session and connection observer for this application process. */
class HelloButlerApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var session: SessionManager
        private set

    /** Start restoration once and retry when Android reports an available default network. */
    override fun onCreate() {
        super.onCreate()
        session = SessionManager(this, scope)
        getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch { session.reconnect() }
                }
            },
        )
    }
}
