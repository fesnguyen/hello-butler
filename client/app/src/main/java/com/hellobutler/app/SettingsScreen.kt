// Edits the accepted profile, keeps rejected drafts and confirms private navigation actions.
package com.hellobutler.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.io.IOException

/** Edit only the display name, reconciling newer server versions before a deliberate save. */
@Composable
internal fun SettingsScreen(
    session: SessionManager,
    profile: ProfileResponse,
    onContext: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf(profile.displayName.orEmpty()) }
    var baseName by rememberSaveable { mutableStateOf(profile.displayName.orEmpty()) }
    var baseVersion by rememberSaveable { mutableStateOf(profile.profileVersion) }
    var conflict by rememberSaveable { mutableStateOf(false) }
    var reconciled by rememberSaveable { mutableStateOf(false) }
    var discardConfirmation by rememberSaveable { mutableStateOf(false) }
    var signOutConfirmation by rememberSaveable { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val changed = draft.trim() != baseName
    val needsReload = conflict || (changed && baseVersion != profile.profileVersion)

    /** Track the accepted version, keeping the draft only when the user reconciles it. */
    fun acceptProfile(accepted: ProfileResponse, keepDraft: Boolean = false) {
        baseName = accepted.displayName.orEmpty()
        baseVersion = accepted.profileVersion
        if (!keepDraft) draft = baseName
        conflict = false
        reconciled = keepDraft && draft.trim() != baseName
    }

    /** Fetch current Settings data and leave a draft intact until it is explicitly reconciled. */
    suspend fun loadProfile(reconcile: Boolean) {
        loading = true
        loadError = null
        try {
            val accepted = session.profile()
            if (reconcile || (draft.trim() == baseName && !conflict)) {
                acceptProfile(accepted, keepDraft = reconcile && draft.trim() != baseName)
                if (reconcile) saveError = null
            }
        } catch (_: IOException) {
            loadError = "Could not load the latest profile. Check the connection and retry."
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            loadError = "Could not load the latest profile. Please retry."
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { loadProfile(reconcile = false) }
    LaunchedEffect(profile.profileVersion) {
        if (!saving && !changed && !conflict && profile.profileVersion > baseVersion) {
            acceptProfile(profile)
        }
    }

    /** Save against the last accepted base version and surface a stale version for reconciliation. */
    fun save() {
        if (loading || saving || !changed || needsReload || draft.length > 120) return
        saving = true
        saveError = null
        scope.launch {
            try {
                acceptProfile(session.updateProfile(baseVersion, draft))
            } catch (error: HttpException) {
                if (error.code() == 409) conflict = true
                else saveError = "Could not save. Please retry."
            } catch (_: IOException) {
                saveError = "Could not save. Check the connection and retry."
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                saveError = "Could not save. Please retry."
            } finally {
                saving = false
            }
        }
    }

    /** App-bar and system Back both confirm before discarding an edited name. */
    fun back() {
        if (changed) discardConfirmation = true else onBack()
    }
    BackHandler(onBack = ::back)

    Column(Modifier.fillMaxSize()) {
        // Fixed app bar above the scrolling profile editor.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = ::back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Settings", fontFamily = FontFamily.Serif, fontSize = 26.sp, color = Ink)
        }

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IdentityMark(modifier = Modifier.align(Alignment.CenterHorizontally), height = 112)
            if (loading || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    draft = it
                    saveError = null
                },
                enabled = !saving,
                label = { Text("Display name") },
                supportingText = { Text("${draft.length}/120") },
                modifier = Modifier.fillMaxWidth(),
                isError = draft.length > 120,
            )
            OutlinedTextField(
                value = profile.email,
                onValueChange = {},
                enabled = false,
                label = { Text("Email") },
                modifier = Modifier.fillMaxWidth(),
            )
            // Conflict recovery reloads the base version without resubmitting the draft.
            if (needsReload) {
                Text(
                    "The profile changed elsewhere. Reload to keep your draft and review it.",
                    color = Error,
                )
            }
            if (reconciled && !needsReload) {
                Text(
                    if (baseName.isEmpty()) "The accepted profile has no display name."
                    else "Current saved name: $baseName",
                )
            }
            loadError?.let { Text(it, color = Error) }
            saveError?.let { Text(it, color = Error) }
            if (needsReload || loadError != null) {
                TextButton(
                    onClick = {
                        loading = true
                        val reconcile = needsReload
                        scope.launch { loadProfile(reconcile) }
                    },
                    enabled = !loading && !saving,
                ) {
                    Text(if (needsReload) "Reload and keep draft" else "Retry profile load")
                }
            }
            Button(
                onClick = ::save,
                enabled = !loading && !saving && changed && !needsReload && draft.length <= 120,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Forest),
            ) {
                Text(if (saving) "Saving…" else "Save")
            }
            TextButton(onClick = { onContext(false) }, enabled = !changed && !saving, modifier = Modifier.fillMaxWidth()) {
                Text("Personal Context")
            }
            TextButton(onClick = { onContext(true) }, enabled = !changed && !saving, modifier = Modifier.fillMaxWidth()) {
                Text("Preferences")
            }
            TextButton(
                onClick = { signOutConfirmation = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColors(contentColor = Error),
            ) {
                Text("Sign out")
            }
        }
    }

    // Confirm actions that discard a draft or leave the private session.
    if (discardConfirmation) {
        AlertDialog(
            onDismissRequest = { discardConfirmation = false },
            title = { Text("Discard changes?") },
            confirmButton = {
                TextButton(onClick = {
                    discardConfirmation = false
                    onBack()
                }) { Text("Discard") }
            },
            dismissButton = {
                TextButton(onClick = { discardConfirmation = false }) { Text("Keep editing") }
            },
        )
    }
    if (signOutConfirmation) {
        AlertDialog(
            onDismissRequest = { signOutConfirmation = false },
            title = { Text("Sign out?") },
            confirmButton = {
                TextButton(onClick = {
                    signOutConfirmation = false
                    session.logout()
                }) { Text("Sign out", color = Error) }
            },
            dismissButton = {
                TextButton(onClick = { signOutConfirmation = false }) { Text("Cancel") }
            },
        )
    }
}
