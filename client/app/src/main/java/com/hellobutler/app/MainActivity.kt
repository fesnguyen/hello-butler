package com.hellobutler.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.io.IOException

private val Forest = Color(0xFF285E4B)
private val Cream = Color(0xFFF8F6EF)
private val Ink = Color(0xFF17201D)
private val Amber = Color(0xFFC6843B)
private val Error = Color(0xFFA93D3D)

/** Application entry point; gates private UI behind the real account session. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val session = SessionManager(applicationContext)
        val googleSignIn = GoogleSignInManager(this)
        enableEdgeToEdge()
        setContent {
            HelloButlerTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Cream) {
                    val state by session.state.collectAsState()
                    var destination by rememberSaveable { mutableStateOf("home") }

                    when (val current = state) {
                        is AppState.Restoring -> RestoringScreen()
                        is AppState.SignedOut,
                        is AppState.Authenticating,
                        -> AuthenticationFlow(
                            session = session,
                            googleSignIn = googleSignIn,
                            busy = current is AppState.Authenticating,
                        )
                        is AppState.SignedIn -> {
                            if (destination == "settings") {
                                SettingsScreen(
                                    session = session,
                                    profile = current.profile,
                                    onBack = { destination = "home" },
                                )
                            } else {
                                HomeScreen(
                                    profile = current.profile,
                                    offline = false,
                                    onSettings = { destination = "settings" },
                                )
                            }
                        }
                        is AppState.Offline -> {
                            if (destination == "settings") {
                                SettingsScreen(
                                    session = session,
                                    profile = current.profile,
                                    onBack = { destination = "home" },
                                )
                            } else {
                                HomeScreen(
                                    profile = current.profile,
                                    offline = true,
                                    onSettings = { destination = "settings" },
                                    onRetry = { session.restore() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HelloButlerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
            primary = Forest,
            onPrimary = Color.White,
            surface = Color(0xFFFFFDF7),
            onSurface = Ink,
            error = Error,
        ),
        content = content,
    )
}

@Composable
private fun IdentityMark(modifier: Modifier = Modifier, height: Int = 120) {
    Image(
        painter = painterResource(R.drawable.butler_identity),
        contentDescription = "Butler",
        contentScale = ContentScale.Fit,
        modifier = modifier.size(width = 120.dp, height = height.dp),
    )
}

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

@Composable
private fun AuthenticationFlow(
    session: SessionManager,
    googleSignIn: GoogleSignInManager,
    busy: Boolean,
) {
    var registration by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var emailError by rememberSaveable { mutableStateOf<String?>(null) }
    var passwordError by rememberSaveable { mutableStateOf<String?>(null) }
    var requestError by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        IdentityMark(height = 136)
        Text(
            text = if (registration) "Create your account" else "Welcome back",
            fontFamily = FontFamily.Serif,
            fontSize = 32.sp,
            lineHeight = 38.sp,
            color = Ink,
            modifier = Modifier.padding(vertical = 12.dp),
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFFFFDF7)),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = {
                        if (!busy) {
                            scope.launch {
                                val idToken = googleSignIn.getIdToken()
                                if (idToken == null) {
                                    requestError = if (BuildConfig.GOOGLE_SERVER_CLIENT_ID.isBlank()) {
                                        "Google sign-in is not configured"
                                    } else {
                                        "Google sign-in was cancelled or unavailable"
                                    }
                                } else {
                                    try {
                                        session.google(idToken)
                                    } catch (error: Exception) {
                                        requestError = readableAuthError(error)
                                    }
                                }
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(),
                ) {
                    Text("Continue with Google")
                }
                Text("or use email", color = Ink, fontSize = 14.sp)

                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        emailError = null
                        requestError = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Email") },
                    isError = emailError != null,
                    supportingText = {
                        emailError?.let { Text(it, color = Error) }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                    singleLine = true,
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        passwordError = null
                        requestError = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Password") },
                    isError = passwordError != null,
                    supportingText = {
                        if (passwordError != null) Text(passwordError ?: "", color = Error)
                        else if (registration) Text("Use at least 8 characters", color = Ink)
                    },
                    visualTransformation =
                        if (passwordVisible) VisualTransformation.None
                        else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector =
                                    if (passwordVisible) Icons.Filled.VisibilityOff
                                    else Icons.Filled.Visibility,
                                contentDescription =
                                    if (passwordVisible) "Hide password" else "Show password",
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            submitAuthentication(
                                session = session,
                                scope = scope,
                                registration = registration,
                                email = email,
                                password = password,
                                setEmailError = { emailError = it },
                                setPasswordError = { passwordError = it },
                                setRequestError = { requestError = it },
                            )
                        },
                    ),
                    singleLine = true,
                )

                requestError?.let {
                    Text(it, color = Error, fontSize = 14.sp)
                }

                Button(
                    onClick = {
                        submitAuthentication(
                            session = session,
                            scope = scope,
                            registration = registration,
                            email = email,
                            password = password,
                            setEmailError = { emailError = it },
                            setPasswordError = { passwordError = it },
                            setRequestError = { requestError = it },
                        )
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Forest),
                ) {
                    if (busy) CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = Color.White,
                        strokeWidth = 2.dp,
                    )
                    else Text(if (registration) "Create account" else "Sign in")
                }

                TextButton(
                    onClick = {
                        registration = !registration
                        password = ""
                        passwordVisible = false
                        emailError = null
                        passwordError = null
                        requestError = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                ) {
                    Text(
                        if (registration) "Back to sign in" else "Create an account",
                        color = Forest,
                    )
                }
            }
        }
    }
}

private fun submitAuthentication(
    session: SessionManager,
    scope: kotlinx.coroutines.CoroutineScope,
    registration: Boolean,
    email: String,
    password: String,
    setEmailError: (String?) -> Unit,
    setPasswordError: (String?) -> Unit,
    setRequestError: (String?) -> Unit,
) {
    val normalized = email.trim()
    if (!android.util.Patterns.EMAIL_ADDRESS.matcher(normalized).matches()) {
        setEmailError("Enter a valid email")
        return
    }
    if (registration && password.length < 8) {
        setPasswordError("Use at least 8 characters")
        return
    }
    if (!registration && password.isEmpty()) {
        setPasswordError("Enter your password")
        return
    }
    setEmailError(null)
    setPasswordError(null)
    setRequestError(null)
    scope.launch {
        try {
            if (registration) session.register(normalized, password)
            else session.login(normalized, password)
        } catch (error: Exception) {
            setRequestError(readableAuthError(error))
        }
    }
}

private fun readableAuthError(error: Exception): String {
    if (error is IOException) return "Could not connect. Check the backend and retry."
    if (error is HttpException) {
        return when (error.code()) {
            409 -> "Email is already registered"
            401 -> "Email or password is incorrect"
            503 -> "Google sign-in is unavailable"
            else -> "Request failed. Please retry."
        }
    }
    return "Request failed. Please retry."
}

@Composable
private fun HomeScreen(
    profile: ProfileResponse,
    offline: Boolean,
    onSettings: () -> Unit,
    onRetry: () -> Unit = {},
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        IdentityMark(height = 180)
        Text(
            text = profile.displayName?.let { "Welcome, $it" } ?: "Welcome",
            fontFamily = FontFamily.Serif,
            fontSize = 32.sp,
            lineHeight = 38.sp,
            color = Ink,
        )
        if (offline) {
            Text(
                "Offline session",
                color = Amber,
                modifier = Modifier.padding(top = 8.dp),
            )
            TextButton(onClick = onRetry) {
                Text("Retry connection", color = Forest)
            }
        }
        Button(
            onClick = onSettings,
            modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Forest),
        ) {
            Icon(Icons.Filled.Settings, contentDescription = null)
            Text("Settings", modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun SettingsScreen(
    session: SessionManager,
    profile: ProfileResponse,
    onBack: () -> Unit,
) {
    var draft by remember(profile.profileVersion) {
        mutableStateOf(profile.displayName ?: "")
    }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var signOutConfirmation by remember { mutableStateOf(false) }
    var discardConfirmation by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val changed = draft.trim() != (profile.displayName ?: "")

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                if (changed) discardConfirmation = true else onBack()
            }) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Settings", fontFamily = FontFamily.Serif, fontSize = 26.sp, color = Ink)
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IdentityMark(modifier = Modifier.align(Alignment.CenterHorizontally), height = 112)
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    draft = it
                    error = null
                },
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
            error?.let { Text(it, color = Error) }
            Button(
                onClick = {
                    if (!saving && changed && draft.length <= 120) {
                        saving = true
                        scope.launch {
                            try {
                                session.updateProfile(profile.profileVersion, draft)
                                saving = false
                            } catch (saveError: Exception) {
                                saving = false
                                error =
                                    if (saveError is HttpException && saveError.code() == 409)
                                        "The profile changed elsewhere. Reload and retry."
                                    else if (saveError is IOException)
                                        "Could not save. Check the connection and retry."
                                    else "Could not save. Please retry."
                            }
                        }
                    }
                },
                enabled = !saving && changed && draft.length <= 120,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Forest),
            ) {
                if (saving) CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = Color.White,
                )
                else Text("Save")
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
                    scope.launch { session.logout() }
                }) { Text("Sign out", color = Error) }
            },
            dismissButton = {
                TextButton(onClick = { signOutConfirmation = false }) { Text("Cancel") }
            },
        )
    }
}
