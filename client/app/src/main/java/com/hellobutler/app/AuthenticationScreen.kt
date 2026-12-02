// Owns the public sign-in form, validation and Google picker interaction.
package com.hellobutler.app

import android.util.Patterns
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface as MaterialSurface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.exceptions.GetCredentialException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import retrofit2.HttpException

private enum class AuthAction { Email, Google }

/** Render registration and sign-in with one submission gate for buttons, Done and Google. */
@Composable
internal fun AuthenticationScreen(
    session: SessionManager,
    googleSignIn: GoogleSignInManager,
    authenticating: Boolean,
) {
    var registration by rememberSaveable { mutableStateOf(false) }
    var rememberMe by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var emailError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var requestError by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<AuthAction?>(null) }
    val busy = authenticating || pending != null
    val emailFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    /** Claim the action before launching so rapid taps and keyboard actions share the same gate. */
    fun submit(action: AuthAction, request: suspend () -> Unit) {
        if (pending != null || authenticating) return
        pending = action
        requestError = null
        passwordVisible = false
        focusManager.clearFocus()
        scope.launch {
            try {
                request()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                requestError = readableAuthError(error, action)
            } finally {
                pending = null
            }
        }
    }

    /** Validate the visible form and focus the first field that needs correction. */
    fun submitEmail() {
        if (pending != null || authenticating) return
        val address = email.trim()
        val secret = password
        val createAccount = registration
        emailError = if (Patterns.EMAIL_ADDRESS.matcher(address).matches()) {
            null
        } else {
            "Enter a valid email"
        }
        passwordError = when {
            createAccount && secret.length < 8 -> "Use at least 8 characters"
            secret.isEmpty() -> "Enter your password"
            else -> null
        }
        when {
            emailError != null -> emailFocus.requestFocus()
            passwordError != null -> passwordFocus.requestFocus()
            else -> submit(AuthAction.Email) {
                if (createAccount) session.register(address, secret)
                else session.login(address, secret, remember = rememberMe)
            }
        }
    }

    /** Keep the email when changing modes and clear the old password and validation feedback. */
    fun switchMode() {
        registration = !registration
        password = ""
        passwordVisible = false
        emailError = null
        passwordError = null
        requestError = null
    }
    BackHandler(enabled = registration && !busy, onBack = ::switchMode)

    Column(
        modifier = Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        IdentityMark(height = 100)
        Text(
            text = if (registration) "Create your account" else "Hello Butler",
            style = MaterialTheme.typography.displayLarge,
            color = Ink,
            modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
        )
        Text("A personal butler for your day", modifier = Modifier.padding(bottom = 20.dp))
        MaterialSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = Surface,
            border = BorderStroke(1.dp, SubtleBorder),
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 20.dp)) {
                // Google stays busy from opening the picker through backend verification.
                OutlinedButton(
                    onClick = {
                        if (BuildConfig.GOOGLE_SERVER_CLIENT_ID.isBlank()) {
                            requestError = "Google sign-in is not configured"
                        } else {
                            submit(AuthAction.Google) {
                                session.google(remember = registration || rememberMe, pickIdToken = googleSignIn::getIdToken)
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    border = BorderStroke(1.dp, Outline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Forest),
                ) {
                    if (pending == AuthAction.Google) AuthProgress()
                    else {
                        Image(painterResource(R.drawable.google_sign_in), null, Modifier.size(18.dp))
                        Text("Continue with Google", Modifier.padding(start = 12.dp))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HorizontalDivider(Modifier.weight(1f), color = SubtleBorder)
                    Text("or use email", style = MaterialTheme.typography.bodyMedium)
                    HorizontalDivider(Modifier.weight(1f), color = SubtleBorder)
                }

                // Email credentials and their inline validation.
                ButlerFieldLabel("Email", color = Ink)

                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        emailError = null
                        requestError = null
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp).focusRequester(emailFocus),
                    enabled = !busy,
                    placeholder = { Text("Email") },
                    shape = RoundedCornerShape(6.dp),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Outline),
                    isError = emailError != null,
                    supportingText = emailError?.let { message -> { Text(message, color = Error) } },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
                    singleLine = true,
                )
                ButlerFieldLabel("Password", color = Ink)
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        passwordError = null
                        requestError = null
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).focusRequester(passwordFocus),
                    enabled = !busy,
                    placeholder = { Text("Password") },
                    shape = RoundedCornerShape(6.dp),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Outline),
                    isError = passwordError != null,
                    supportingText = when {
                        passwordError != null -> ({ Text(passwordError.orEmpty(), color = Error) })
                        registration -> ({ Text("Use at least 8 characters", color = Ink) })
                        else -> null
                    },
                    visualTransformation =
                        if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(enabled = !busy, onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Filled.VisibilityOff
                                    else Icons.Filled.Visibility,
                                contentDescription = if (passwordVisible) "Hide password"
                                    else "Show password",
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitEmail() }),
                    singleLine = true,
                )
                if (!registration) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp)
                            .heightIn(min = 48.dp)
                            .toggleable(rememberMe, enabled = !busy, role = Role.Checkbox) { rememberMe = it },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = rememberMe, onCheckedChange = null, enabled = !busy)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text("Remember me", style = MaterialTheme.typography.titleMedium)
                            Text("Stay signed in on this device", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                requestError?.let { Text(it, color = Error, fontSize = 14.sp) }

                // Submit the form or switch modes without losing the email.
                Button(
                    onClick = ::submitEmail,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Forest),
                ) {
                    if (pending == AuthAction.Email) AuthProgress(Color.White)
                    else Text(if (registration) "Create account" else "Sign in")
                }
                TextButton(onClick = ::switchMode, modifier = Modifier.fillMaxWidth().padding(top = 4.dp), enabled = !busy) {
                    Text(if (registration) "Back to sign in" else "Create account", color = Forest)
                }
            }
        }
    }
}

/** Indicate the currently pending authentication action. */
@Composable
private fun AuthProgress(color: Color = Forest) {
    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = color, strokeWidth = 2.dp)
}

/** Keep provider failures distinct from email credentials and expose only safe messages. */
private fun readableAuthError(error: Exception, action: AuthAction): String = when {
    error is IOException -> "Could not connect. Check the backend and retry."
    action == AuthAction.Google -> when {
        error is GetCredentialException -> "Google account selection is unavailable. Try again."
        error is HttpException && error.code() == 409 -> "This email uses another sign-in method."
        error is HttpException && error.code() == 401 -> "Google could not verify this account."
        else -> "Google sign-in is unavailable. Please retry."
    }
    error is HttpException && error.code() == 409 -> "Email is already registered. Sign in instead."
    error is HttpException && error.code() == 401 -> "Email or password is incorrect."
    else -> "Request failed. Please retry."
}
