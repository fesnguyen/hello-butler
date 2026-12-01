package com.hellobutler.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

private val Forest = Color(0xFF285E4B)
private val Cream = Color(0xFFF8F6EF)
private val Ink = Color(0xFF17201D)
private val Amber = Color(0xFFC6843B)
private val Error = Color(0xFFA93D3D)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HelloButlerTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Cream) {
                    ConnectivityScreen()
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
private fun ConnectivityScreen(viewModel: ConnectivityViewModel = viewModel()) {
    val state by viewModel.state.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Hello Butler",
            color = Ink,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Medium,
            fontSize = 38.sp,
            lineHeight = 44.sp,
        )
        Text(
            text = "Project Foundation",
            color = Forest,
            fontSize = 16.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFFFFDF7)),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ResultRow(label = "Backend connection", state = state)
                DatabaseRow(state = state)
                Button(
                    onClick = viewModel::check,
                    enabled = state !is ConnectivityState.Loading &&
                        state !is ConnectivityState.Retrying,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Forest),
                ) {
                    Text("Check again")
                }
            }
        }
    }
}

@Composable
private fun ResultRow(label: String, state: ConnectivityState) {
    val (text, color) = when (state) {
        ConnectivityState.Loading, ConnectivityState.Retrying -> "Checking..." to Amber
        ConnectivityState.ConnectedReady, ConnectivityState.ConnectedNotReady -> "Connected" to Forest
        ConnectivityState.Unavailable -> "Unavailable" to Error
    }
    Column {
        Text(label, color = Ink, fontSize = 14.sp)
        Text(text, color = color, fontSize = 21.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun DatabaseRow(state: ConnectivityState) {
    val (text, color) = when (state) {
        ConnectivityState.Loading, ConnectivityState.Retrying -> "Checking..." to Amber
        ConnectivityState.ConnectedReady -> "Ready" to Forest
        ConnectivityState.ConnectedNotReady -> "Not Ready" to Error
        ConnectivityState.Unavailable -> "Unknown" to Ink
    }
    Column {
        Text("Database readiness", color = Ink, fontSize = 14.sp)
        Text(text, color = color, fontSize = 21.sp, fontWeight = FontWeight.Medium)
    }
}
