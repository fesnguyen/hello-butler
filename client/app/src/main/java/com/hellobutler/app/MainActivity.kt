// Gates navigation on the application session and hosts the Compose screens.
package com.hellobutler.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shows exactly one public or account-owned navigation surface. */
class MainActivity : ComponentActivity() {
    /** Reuse the process session when Android recreates this activity. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val session = (application as HelloButlerApplication).session
        val googleSignIn = GoogleSignInManager(this)
        enableEdgeToEdge()
        setContent {
            HelloButlerTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Cream) {
                    val state by session.state.collectAsState()
                    Surface(
                        modifier = Modifier.safeDrawingPadding(),
                        color = Cream,
                    ) {
                        when (val current = state) {
                            AppState.Restoring -> RestoringScreen()
                            AppState.RestoreUnavailable -> RestoreUnavailableScreen(
                                onRetry = session::reconnect,
                                onSignOut = session::logout,
                            )
                            AppState.SignedOut, AppState.Authenticating -> AuthenticationScreen(
                                session = session,
                                googleSignIn = googleSignIn,
                                authenticating = current == AppState.Authenticating,
                            )
                            is AppState.Active -> key(current.generation) {
                                var showSettings by rememberSaveable { mutableStateOf(false) }
                                if (showSettings) {
                                    SettingsScreen(session, current.profile) { showSettings = false }
                                } else {
                                    HomeScreen(
                                        profile = current.profile,
                                        offline = current.offline,
                                        onSettings = { showSettings = true },
                                        onRetry = session::reconnect,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Keep the public gate visible until the cached session has been checked. */
@Composable
private fun RestoringScreen() {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        IdentityMark(height = 140)
        Text(
            "Restoring session...",
            fontFamily = FontFamily.Serif,
            fontSize = 26.sp,
            color = Ink,
            modifier = Modifier.padding(top = 16.dp),
        )
        CircularProgressIndicator(color = Forest, modifier = Modifier.padding(top = 20.dp))
    }
}

/** Offer recovery when the stored account cannot yet be shown or revalidated. */
@Composable
private fun RestoreUnavailableScreen(onRetry: () -> Unit, onSignOut: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        IdentityMark(height = 140)
        Text("Connect to restore your session.", color = Ink)
        TextButton(onClick = onRetry) { Text("Retry connection") }
        TextButton(onClick = onSignOut) { Text("Sign out") }
    }
}
