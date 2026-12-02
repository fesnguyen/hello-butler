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
                                var contextBackPage by rememberSaveable { mutableStateOf("main") }
                                var contextDraft by remember { mutableStateOf<ContextValue?>(null) }
                                when (page) {
                                    "context", "preferences" -> PersonalContextScreen(
                                        butlerApp.butler, current, page == "preferences",
                                        onBack = {
                                            page = contextBackPage
                                            contextTarget = null
                                            contextDraft = null
                                        },
                                        initialEditId = contextTarget,
                                        initialValue = contextDraft,
                                    )
                                    "events", "main" -> DailyEventsScreen(
                                        butlerApp.butler,
                                        current,
                                        onBack = { page = "main" },
                                        onProfile = { page = "profile" },
                                        onPersonalContext = { page = "context" },
                                        onLogout = session::logout,
                                        onOpenConversation = { mode ->
                                            // The main screen owns the overlay; this entry is kept for compatibility.
                                        },
                                        onOpenContext = { occurrence, series ->
                                            val record = occurrence.record
                                            val value = record.value
                                            when {
                                                series -> {
                                                    contextTarget = value?.exceptionTo ?: record.id
                                                    contextDraft = null
                                                }
                                                value?.exceptionTo != null -> {
                                                    contextTarget = record.id
                                                    contextDraft = null
                                                }
                                                else -> {
                                                    contextTarget = null
                                                    contextDraft = value?.copy(
                                                        startDate = occurrence.occurrenceDate,
                                                        endDate = occurrence.occurrenceDate,
                                                        weekdays = null,
                                                        exceptionTo = record.id,
                                                    )
                                                }
                                            }
                                            contextBackPage = "events"
                                            page = "context"
                                        },
                                        onSkipOccurrence = { occurrence ->
                                            val record = occurrence.record
                                            val value = record.value
                                            if (value != null) {
                                                if (value.exceptionTo != null) {
                                                    contextTarget = record.id
                                                    contextDraft = null
                                                } else {
                                                    contextTarget = null
                                                    contextDraft = value.copy(
                                                        startDate = occurrence.occurrenceDate,
                                                        endDate = occurrence.occurrenceDate,
                                                        weekdays = null,
                                                        exceptionTo = record.id,
                                                        suppressed = true,
                                                    )
                                                }
                                                contextBackPage = "events"
                                                page = "context"
                                            }
                                        },
                                    )
                                    "profile", "settings" -> SettingsScreen(
                                        session, current.profile,
                                        onContext = { preferences -> page = if (preferences) "preferences" else "context" },
                                        onBack = { page = "main" },
                                    )
                                    else -> DailyEventsScreen(
                                        butlerApp.butler,
                                        current,
                                        onBack = { page = "main" },
                                        onProfile = { page = "profile" },
                                        onPersonalContext = { page = "context" },
                                        onLogout = session::logout,
                                        onOpenConversation = {},
                                        onOpenContext = { occurrence, series ->
                                            val record = occurrence.record
                                            val value = record.value
                                            if (series) {
                                                contextTarget = value?.exceptionTo ?: record.id
                                                contextDraft = null
                                            } else {
                                                contextTarget = record.id
                                                contextDraft = null
                                            }
                                            contextBackPage = "main"
                                            page = "context"
                                        },
                                        onSkipOccurrence = { occurrence ->
                                            val record = occurrence.record
                                            val value = record.value
                                            if (value != null) {
                                                contextTarget = null
                                                contextDraft = value.copy(
                                                    startDate = occurrence.occurrenceDate,
                                                    endDate = occurrence.occurrenceDate,
                                                    exceptionTo = record.id,
                                                    suppressed = true,
                                                )
                                                contextBackPage = "main"
                                                page = "context"
                                            }
                                        },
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
