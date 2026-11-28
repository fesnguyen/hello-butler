package com.hellobutler.app.ui.main

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.hellobutler.app.execution.ScheduleRestoreWorker
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.hellobutler.app.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.hellobutler.app.data.local.DailyEventEntity
import com.hellobutler.app.data.remote.UpcomingEventDto
import com.hellobutler.app.execution.SpeechForegroundService
import com.hellobutler.app.execution.SpeechPlaybackState
import com.hellobutler.app.execution.ButlerAudioPlaybackService
import com.hellobutler.app.speech.ButlerAudioRecorder
import com.hellobutler.app.speech.shouldDiscardVoiceCapture
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onUserSettings: () -> Unit,
    onLogout: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val events by viewModel.events.collectAsState()
    val upcomingEvents by viewModel.upcomingEvents.collectAsState()
    val messages by viewModel.messages.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val speaking by SpeechPlaybackState.speaking.collectAsState()
    var exactAlarmsAllowed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        exactAlarmsAllowed = Build.VERSION.SDK_INT < 31 ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        ScheduleRestoreWorker.enqueue(context)
        onPauseOrDispose { }
    }
    val recorder = remember { ButlerAudioRecorder(context) }
    val listeningTone = remember { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45) }
    var captureStartJob by remember { mutableStateOf<Job?>(null) }
    var captureValidationJob by remember { mutableStateOf<Job?>(null) }
    var capturePending by remember { mutableStateOf(false) }
    var captureStartedAtMillis by remember { mutableLongStateOf(0L) }
    var selectedEvent by remember { mutableStateOf<DailyEventEntity?>(null) }
    var creatingEvent by remember { mutableStateOf(false) }
    var selectedUpcoming by remember { mutableStateOf<UpcomingEventDto?>(null) }
    var tapTalkSession by remember { mutableStateOf(false) }
    var microphonePermissionRevision by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            viewModel.consumeWidgetTalk()
            viewModel.captureError("Microphone permission is required for voice input")
        }
        microphonePermissionRevision++
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    DisposableEffect(Unit) {
        onDispose {
            captureStartJob?.cancel()
            captureValidationJob?.cancel()
            recorder.cancel()
            if (viewModel.state.value.recording || tapTalkSession) viewModel.cancelRecording()
            listeningTone.release()
        }
    }
    LaunchedEffect(Unit) {
        if (
            !viewModel.state.value.widgetTalkPending &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun startCapture(mode: CaptureMode): Boolean {
        viewModel.openConversation()
        if (viewModel.state.value.recording || capturePending || captureValidationJob != null) return false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return false
        }
        capturePending = true
        captureStartJob = scope.launch {
            delay(LISTENING_CUE_DELAY_MILLIS)
            if (!capturePending) return@launch
            runCatching { recorder.start() }.fold(
                onSuccess = {
                    captureStartedAtMillis = SystemClock.elapsedRealtime()
                    capturePending = false
                    viewModel.beginRecording(mode)
                    listeningTone.startTone(ToneGenerator.TONE_PROP_BEEP, LISTENING_CUE_DURATION_MILLIS)
                },
                onFailure = {
                    capturePending = false
                    tapTalkSession = false
                    viewModel.captureError(it.message ?: "Recording could not start")
                },
            )
        }
        return true
    }

    fun finishCapture() {
        val pendingStart = captureStartJob
        captureStartJob = null
        if (capturePending) {
            capturePending = false
            pendingStart?.cancel()
            return
        }
        if (captureStartedAtMillis == 0L) return
        val elapsedMillis = SystemClock.elapsedRealtime() - captureStartedAtMillis
        captureStartedAtMillis = 0L
        if (shouldDiscardVoiceCapture(elapsedMillis)) {
            recorder.cancel()
            viewModel.cancelRecording()
            return
        }
        val recording = recorder.stop()
        if (recording == null) {
            viewModel.finishRecording(null)
            return
        }
        captureValidationJob = scope.launch {
            var handedOff = false
            try {
                if (withTimeoutOrNull(10_000) { recorder.containsSpeech(recording) } == true) {
                    viewModel.finishRecording(recording)
                    handedOff = true
                } else {
                    viewModel.cancelRecording()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                viewModel.captureError("I couldn't check that recording. Please try again.")
            } finally {
                if (!handedOff) recording.delete()
                captureValidationJob = null
            }
        }.also { job ->
            // A cancelled composition scope may never enter the coroutine body.
            job.invokeOnCompletion { if (job.isCancelled) recording.delete() }
        }
    }

    fun cancelCapture() {
        captureStartJob?.cancel()
        captureStartJob = null
        captureValidationJob?.cancel()
        capturePending = false
        captureStartedAtMillis = 0L
        recorder.cancel()
        tapTalkSession = false
        viewModel.cancelRecording()
    }

    LaunchedEffect(state.widgetTalkPending, microphonePermissionRevision, lifecycleState) {
        if (state.widgetTalkPending && lifecycleState == Lifecycle.State.RESUMED) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                viewModel.consumeWidgetTalk()
                tapTalkSession = true
                startCapture(CaptureMode.TALK)
            }
        }
    }
    LaunchedEffect(state.overlayVisible) {
        if (!state.overlayVisible && (tapTalkSession || capturePending || captureStartedAtMillis != 0L || captureValidationJob != null)) {
            cancelCapture()
            viewModel.dismissOverlay()
        }
    }
    val cancelOnBackground by rememberUpdatedState {
        if (tapTalkSession || capturePending || captureStartedAtMillis != 0L || captureValidationJob != null) cancelCapture()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) cancelOnBackground()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TodayHeader(
                onRefresh = viewModel::refreshPreparedDays,
                onAddEvent = {
                    creatingEvent = true
                    selectedEvent = DailyEventEntity(
                        id = UUID.randomUUID().toString(), dailyPlanId = null,
                        eventDate = LocalDate.now().toString(), title = "", description = null,
                        eventType = "custom", status = "planned", startTime = null, endTime = null,
                        durationMinutes = null, scheduledPrecision = null, content = null,
                        reminderMinutesBefore = null, speakAloud = false, sortOrder = events.size,
                        version = 0, origin = "user", syncedFromServer = false,
                        playbackAttemptedAt = null,
                    )
                },
                onRecreateToday = viewModel::recreateTodayPlan,
                recreatingToday = state.recreatingToday,
                onUserSettings = onUserSettings,
                onLogout = onLogout,
            )
        },
        bottomBar = {
            if (tapTalkSession && (state.recording || capturePending)) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (capturePending) "Starting Talk…" else "Listening…", Modifier.weight(1f))
                        TextButton(onClick = ::cancelCapture) { Text("Cancel") }
                        Button(enabled = state.recording && captureValidationJob == null, onClick = { finishCapture(); tapTalkSession = false }) { Text("Send") }
                    }
                }
            } else {
                ButlerControlBar(
                    enabled = !state.recording && !capturePending,
                    activeMode = state.captureMode,
                    recording = state.recording,
                    onVoicePressed = ::startCapture,
                    onVoiceReleased = ::finishCapture,
                    onVoiceCancelled = ::cancelCapture,
                    onText = viewModel::openTextComposer,
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!exactAlarmsAllowed) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Automatic speech needs alarm access. Otherwise, allow notifications and tap Listen when a reminder arrives.",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = {
                            context.startActivity(Intent(
                                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:${context.packageName}"),
                            ))
                        }) { Text("Enable") }
                    }
                }
            }
            if (speaking) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Butler is speaking", Modifier.weight(1f))
                        TextButton(onClick = { SpeechForegroundService.stop(context) }) { Text("Stop") }
                    }
                }
            }
            if (!state.overlayVisible) {
                state.error?.let { message ->
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (events.isEmpty() && upcomingEvents.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyDay(viewModel::openConversation) }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        item {
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Your day", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                val done = events.count { it.status.equals("completed", true) }
                                Text(done.toString() + " of " + events.size + " complete", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        items(events, key = { it.id }) { event -> DailyEventCard(event) { selectedEvent = event } }
                        if (upcomingEvents.isNotEmpty()) {
                            item { UpcomingDivider() }
                            items(upcomingEvents, key = { it.id }) { event ->
                                UpcomingEventCard(event) { selectedUpcoming = event }
                            }
                        }
                    }
                }
                if (state.overlayVisible) {
                    ButlerConversationOverlay(
                        state = state,
                        messages = messages,
                        onDraftChanged = viewModel::editDraft,
                        onSendText = viewModel::sendText,
                        onPlay = { requestId, private -> ButlerAudioPlaybackService.play(context, requestId, private) },
                        onStop = { ButlerAudioPlaybackService.stop(context) },
                        onClose = { cancelCapture(); viewModel.dismissOverlay() },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
    selectedEvent?.let { event ->
        EventDetailDialog(
            event = event,
            onDismiss = { selectedEvent = null; creatingEvent = false },
            onDelete = {
                if (!creatingEvent) viewModel.deleteEvent(event)
                selectedEvent = null
                creatingEvent = false
            },
            onSave = {
                viewModel.updateEvent(it)
                selectedEvent = null
                creatingEvent = false
            },
        )
    }
    selectedUpcoming?.let { event ->
        UpcomingEventDialog(
            event = event,
            onDismiss = { selectedUpcoming = null },
            onMutate = { action, scope, title, startsOn, endsOn, startTime, endTime ->
                viewModel.mutateUpcomingEvent(
                    event, action, scope, title, startsOn, endsOn, startTime, endTime,
                )
                selectedUpcoming = null
            },
        )
    }
}

private const val LISTENING_CUE_DELAY_MILLIS = 100L
private const val LISTENING_CUE_DURATION_MILLIS = 80

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TodayHeader(
    onRefresh: () -> Unit,
    onAddEvent: () -> Unit,
    onRecreateToday: () -> Unit,
    recreatingToday: Boolean,
    onUserSettings: () -> Unit,
    onLogout: () -> Unit,
) {
    val today = remember { LocalDate.now() }
    var accountMenuOpen by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            Column {
                Text(today.format(DateTimeFormatter.ofPattern("EEEE")), style = MaterialTheme.typography.headlineMedium)
                Text(today.format(DateTimeFormatter.ofPattern("MMMM d")), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        navigationIcon = {
            Surface(Modifier.padding(start = 14.dp, end = 6.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                Image(painterResource(R.drawable.butler_identity), "Hello Butler", Modifier.padding(6.dp).size(32.dp))
            }
        },
        actions = {
            IconButton(onClick = onAddEvent) { Icon(Icons.Default.Add, "Add event") }
            IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, "Refresh prepared days") }
            Box {
                IconButton(onClick = { accountMenuOpen = true }) { Icon(Icons.Outlined.AccountCircle, "Account menu") }
                DropdownMenu(expanded = accountMenuOpen, onDismissRequest = { accountMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("User Settings") },
                        onClick = { accountMenuOpen = false; onUserSettings() },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(if (recreatingToday) "Recreating today's plan…" else "Recreate today's plan") },
                        onClick = { accountMenuOpen = false; onRecreateToday() },
                        enabled = !recreatingToday,
                    )
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Log out") }, onClick = { accountMenuOpen = false; onLogout() })
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}
