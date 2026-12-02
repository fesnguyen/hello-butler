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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
        val butlerApp = application as HelloButlerApplication
        val session = butlerApp.session
        val googleSignIn = GoogleSignInManager(this)
        enableEdgeToEdge()
        setContent {
            HelloButlerTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Cream) {
                    val state by session.state.collectAsState()
                    val cleaning by butlerApp.cleaning.collectAsState()
                    Surface(
                        modifier = Modifier.safeDrawingPadding(),
                        color = Cream,
                    ) {
                        when (val current = if (cleaning) AppState.Restoring else state) {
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
                                var page by rememberSaveable { mutableStateOf("main") }
                                var contextTarget by rememberSaveable { mutableStateOf<String?>(null) }
                                var contextDraftJson by rememberSaveable { mutableStateOf<String?>(null) }
                                val mainState = rememberSaveableStateHolder()

                                // Upcoming edits share the same editor and retain occurrence scope.
                                fun openOccurrence(occurrence: UpcomingOccurrence, series: Boolean, skip: Boolean) {
                                    val record = occurrence.record
                                    val value = record.value ?: return
                                    contextTarget = when {
                                        series -> value.exceptionTo ?: record.id
                                        value.exceptionTo != null -> record.id
                                        else -> null
                                    }
                                    val draft = when {
                                        series -> null
                                        value.exceptionTo != null -> if (skip) value.copy(suppressed = true) else null
                                        else -> value.copy(
                                            startDate = occurrence.occurrenceDate,
                                            endDate = occurrence.occurrenceDate,
                                            weekdays = null,
                                            exceptionTo = record.id,
                                            suppressed = skip,
                                        )
                                    }
                                    contextDraftJson = draft?.let {
                                        backendJson.encodeToString(ContextValue.serializer(), it)
                                    }
                                    page = "context"
                                }
                                when (page) {
                                    "context" -> PersonalContextScreen(
                                        butlerApp.butler, current,
                                        onBack = {
                                            page = "main"
                                            contextTarget = null
                                            contextDraftJson = null
                                        },
                                        initialEditId = contextTarget,
                                        initialValue = remember(contextDraftJson) {
                                            contextDraftJson?.let {
                                                backendJson.decodeFromString(ContextValue.serializer(), it)
                                            }
                                        },
                                    )
                                    "profile" -> ProfileScreen(
                                        session, current.profile, googleSignIn,
                                        onBack = { page = "main" },
                                    )
                                    else -> mainState.SaveableStateProvider("main") {
                                        DailyEventsScreen(
                                            butlerApp.butler,
                                            current,
                                            onProfile = { page = "profile" },
                                            onPersonalContext = { page = "context" },
                                            onLogout = session::logout,
                                            onOpenContext = { occurrence, series ->
                                                openOccurrence(occurrence, series, skip = false)
                                            },
                                            onSkipOccurrence = { openOccurrence(it, series = false, skip = true) },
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
