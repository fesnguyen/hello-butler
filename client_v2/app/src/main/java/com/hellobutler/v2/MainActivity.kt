// Hosts the temporary V2 connectivity screen and displays the outcome of each check.

package com.hellobutler.v2

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hellobutler.v2.ui.theme.HelloButlerTheme
import kotlinx.coroutines.launch

/** Launches the V2 app with a connectivity check against its configured backend. */
class MainActivity : ComponentActivity() {
    /** Creates the HTTP client and sets up the Compose screen at launch. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val backend = BackendHealth(BuildConfig.BACKEND_BASE_URL)
        setContent {
            HelloButlerTheme { ConnectivityScreen(backend) }
        }
    }
}

/** Lets the user run a health check, read the result, and retry failures. */
@Composable
private fun ConnectivityScreen(backend: BackendHealth) {
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<HealthResult?>(null) }
    val status = when (val outcome = result) {
        HealthResult.Connected -> stringResource(R.string.backend_connected)
        HealthResult.Unreachable -> stringResource(R.string.backend_unreachable)
        HealthResult.InvalidResponse -> stringResource(R.string.backend_invalid_response)
        HealthResult.InvalidUrl -> stringResource(R.string.backend_invalid_url)
        is HealthResult.HttpError -> stringResource(R.string.backend_http_error, outcome.code)
        null -> stringResource(R.string.backend_unchecked)
    }

    Scaffold { insets ->
        Column(
            modifier = Modifier.fillMaxSize().padding(insets).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Show the application identity and current connection status.
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Text(
                text = if (checking) stringResource(R.string.backend_checking) else status,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )

            // 2. Run one check at a time for the lifetime of this screen.
            val buttonLabel = if (!checking && result != null && result != HealthResult.Connected) {
                R.string.retry_backend
            } else {
                R.string.check_backend
            }
            Button(
                enabled = !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        try {
                            result = backend.check()
                        } finally {
                            checking = false
                        }
                    }
                },
            ) {
                Text(stringResource(buttonLabel))
            }
        }
    }
}
