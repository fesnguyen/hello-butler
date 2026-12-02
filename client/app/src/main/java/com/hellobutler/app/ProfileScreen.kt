// Edits the accepted account profile and verifies changes to its email address.
package com.hellobutler.app

import android.util.Patterns
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import retrofit2.HttpException

/** Save the reviewed profile version and retain user input through rejected or offline saves. */
@Composable
internal fun ProfileScreen(
    session: SessionManager,
    profile: ProfileResponse,
    googleSignIn: GoogleSignInManager,
    onBack: () -> Unit,
) {
    var baseJson by rememberSaveable {
        mutableStateOf(backendJson.encodeToString(ProfileResponse.serializer(), profile))
    }
    val base = remember(baseJson) {
        backendJson.decodeFromString(ProfileResponse.serializer(), baseJson)
    }
    var name by rememberSaveable { mutableStateOf(base.displayName.orEmpty()) }
    var email by rememberSaveable { mutableStateOf(base.email) }
    var timezone by rememberSaveable { mutableStateOf(base.timezone) }
    var about by rememberSaveable { mutableStateOf(base.aboutMe.orEmpty()) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var selectTimezone by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var sentTo by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var conflict by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val newEmail = email.trim().lowercase(Locale.ROOT)
    val emailChanged = newEmail != base.email
    val changed = emailChanged || name.trim() != base.displayName.orEmpty() ||
        timezone != base.timezone || about.trim() != base.aboutMe.orEmpty()
    val valid = Patterns.EMAIL_ADDRESS.matcher(newEmail).matches() && name.length <= 120 &&
        about.length <= 10_000
    val needsReload = conflict || profile.profileVersion > base.profileVersion

    /** Adopt an accepted version and retain drafted fields only for a deliberate conflict review. */
    fun adopt(accepted: ProfileResponse, preserveDraft: Boolean) {
        if (preserveDraft) {
            if (name.trim() == base.displayName.orEmpty()) name = accepted.displayName.orEmpty()
            if (!emailChanged) email = accepted.email
            if (timezone == base.timezone) timezone = accepted.timezone
            if (about.trim() == base.aboutMe.orEmpty()) about = accepted.aboutMe.orEmpty()
        } else {
            name = accepted.displayName.orEmpty()
            email = accepted.email
            timezone = accepted.timezone
            about = accepted.aboutMe.orEmpty()
        }
        baseJson = backendJson.encodeToString(ProfileResponse.serializer(), accepted)
        sentTo = null
        code = ""
        conflict = false
    }

    /** Run account work without dropping a draft or exposing credential failures. */
    fun runProfileAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: HttpException) {
                val detail = profileFailureDetail(failure)
                conflict = failure.code() == 409 && detail != "Email is unavailable"
                error = detail ?: "Could not update the profile. Try again."
            } catch (_: IOException) {
                error = "Check the connection and try again. Your draft is still here."
            } catch (_: Exception) {
                error = "Could not update the profile. Try again."
            } finally {
                busy = false
            }
        }
    }

    /** Reauthenticate and send the challenge without saving any profile fields. */
    fun sendCode(secret: String? = null) {
        runProfileAction {
            val googleProof = if (base.requiresGoogleReauthentication) {
                googleSignIn.getIdToken() ?: return@runProfileAction
            } else null
            session.requestEmailChange(EmailChangeRequest(newEmail, base.profileVersion, secret, googleProof))
            sentTo = newEmail
            code = ""
        }
    }

    /** Exit unchanged forms immediately and ask before discarding entered changes. */
    fun back() {
        if (!busy) {
            if (changed) discard = true else onBack()
        }
    }
    BackHandler(onBack = ::back)
    LaunchedEffect(profile.profileVersion) {
        if (!busy && !changed && needsReload) adopt(profile, preserveDraft = false)
    }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 20.dp)) {
        ButlerPageHeading("Profile", onBack = ::back, enabled = !busy)
        val fieldColors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = Surface,
            focusedContainerColor = Surface,
            unfocusedBorderColor = Outline,
        )
        val fieldShape = RoundedCornerShape(9.dp)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            ButlerFieldLabel("Display name")
            OutlinedTextField(
                name, { name = it },
                Modifier.fillMaxWidth().padding(bottom = 12.dp).semantics { contentDescription = "Display name" },
                enabled = !busy, shape = fieldShape, colors = fieldColors,
                singleLine = true, isError = name.length > 120,
                supportingText = if (name.length > 120) ({ Text("Use up to 120 characters") }) else null,
            )
            ButlerFieldLabel("Email")
            OutlinedTextField(
                email, { email = it; error = null },
                Modifier.fillMaxWidth().padding(bottom = 12.dp).semantics { contentDescription = "Email" },
                enabled = !busy, shape = fieldShape, colors = fieldColors, singleLine = true,
                isError = emailChanged && !Patterns.EMAIL_ADDRESS.matcher(newEmail).matches(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            if (emailChanged) {
                Text("Verify the new address before saving.")
                if (sentTo == newEmail) {
                    OutlinedTextField(
                        code, { code = it.trim() }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text("Email verification code") }, singleLine = true,
                    )
                }
                TextButton(
                    enabled = valid && !busy && !needsReload,
                    onClick = {
                        if (base.requiresGoogleReauthentication) sendCode()
                        else showPassword = true
                    },
                ) { Text(if (sentTo == newEmail) "Resend code" else "Send verification code") }
            }
            ButlerFieldLabel("Timezone")
            OutlinedTextField(
                timezone ?: base.localZone().id, {},
                Modifier.fillMaxWidth().padding(bottom = 12.dp).semantics { contentDescription = "Timezone" },
                readOnly = true, enabled = !busy, singleLine = true, shape = fieldShape, colors = fieldColors,
                trailingIcon = {
                    IconButton(onClick = { selectTimezone = true }, enabled = !busy) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Choose timezone", tint = Forest)
                    }
                },
            )
            ButlerFieldLabel("About me")
            OutlinedTextField(
                about, { about = it }, Modifier.fillMaxWidth().semantics { contentDescription = "About me" },
                enabled = !busy, shape = fieldShape, colors = fieldColors,
                minLines = 4, isError = about.length > 10_000,
                supportingText = if (about.length > 10_000) ({ Text("Use up to 10,000 characters") }) else null,
            )
            error?.let { Text(it, color = Error) }
            if (needsReload) {
                Text("The profile changed elsewhere. Reload to review the current profile and keep your edits.")
                TextButton(enabled = !busy, onClick = {
                    runProfileAction { adopt(session.profile(), preserveDraft = true) }
                }) { Text("Reload and keep draft") }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                enabled = changed && valid && !busy && !needsReload &&
                    (!emailChanged || (sentTo == newEmail && code.isNotBlank())),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = Forest.copy(alpha = 0.72f),
                    disabledContentColor = Color.White,
                ),
                onClick = {
                    runProfileAction {
                        val accepted = session.updateProfile(
                            base.profileVersion, name, timezone, about,
                            newEmail.takeIf { emailChanged }, code.takeIf { emailChanged },
                        )
                        adopt(accepted, preserveDraft = false)
                        onBack()
                    }
                },
            ) { Text("Save") }
            OutlinedButton(
                onClick = ::back,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                border = BorderStroke(1.dp, Outline),
            ) { Text("Cancel") }
        }
    }
    if (selectTimezone) {
        TimezonePicker(onClose = { selectTimezone = false }, onSelect = {
            timezone = it
            selectTimezone = false
        })
    }
    if (showPassword) {
        val dismiss = { showPassword = false; password = "" }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("Confirm your password") },
            text = {
                OutlinedTextField(
                    password, { password = it }, label = { Text("Current password") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            },
            dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
            confirmButton = {
                Button(enabled = password.isNotEmpty(), onClick = { sendCode(password); dismiss() }) {
                    Text("Send code")
                }
            },
        )
    }
    if (discard) UnsavedChangesDialog(onKeepEditing = { discard = false }, onDiscard = onBack)
}

/** Filter real IANA zones and select one without creating a separate navigation route. */
@Composable
private fun TimezonePicker(onClose: () -> Unit, onSelect: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val zones = remember { ZoneId.getAvailableZoneIds().sorted() }
    val shown = remember(query) {
        zones.filter { it.contains(query.trim().replace(' ', '_'), ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Timezone") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("Search timezones") }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 240.dp)) {
                    items(shown, key = { it }) { zone ->
                        Text(
                            zone,
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clickable { onSelect(zone) }.padding(12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

/** Display only known profile errors, avoiding raw validation payloads that may include input. */
private fun profileFailureDetail(failure: HttpException): String? {
    val raw = failure.response()?.errorBody()?.string() ?: return null
    val detail = try {
        val body = backendJson.parseToJsonElement(raw) as? JsonObject
        runCatching { body?.get("detail")?.jsonPrimitive?.contentOrNull }.getOrNull()
    } catch (_: SerializationException) {
        null
    }
    return detail?.takeIf {
        it in setOf(
            "Profile changed elsewhere", "Email is unavailable", "Email verification is unavailable",
            "Email verification code is invalid or expired", "Enter a different email address",
            "Wait before requesting another code", "Could not verify the sign-in credential",
            "Google sign-in is not configured", "Google verification is temporarily unavailable",
        )
    }
}
