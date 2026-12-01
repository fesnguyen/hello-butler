// Shows the authenticated landing page and its offline recovery action.
package com.hellobutler.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Welcome the active account and link to its Settings screen. */
@Composable
internal fun HomeScreen(
    profile: ProfileResponse,
    offline: Boolean,
    onSettings: () -> Unit,
    onRetry: () -> Unit,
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
