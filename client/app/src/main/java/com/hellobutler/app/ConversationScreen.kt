// Displays the single account timeline and routes Text and Talk into one request path.
package com.hellobutler.app

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** Keep conversation visible above the composer and reserve one foreground recorder for Talk. */
@Composable
internal fun ConversationScreen(
    repository: ButlerRepository,
    active: AppState.Active,
    onSettings: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val recorder = remember { TalkRecorder(scope) }
    var composing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var recording by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var voiceSubmission by remember { mutableStateOf<Job?>(null) }
    var tapAfterPermission by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var beep by remember { mutableStateOf<ToneGenerator?>(null) }
    val account = active.profile.id
    val messages by remember(account) { repository.messages(account) }.collectAsState(emptyList())
    val requests by remember(account) { repository.interactions(account) }.collectAsState(emptyList())
    val connected by repository.onlineState.collectAsState()
    val offline = active.offline || !connected
    val blocked = offline && requests.any { it.status in unresolvedInteractionStates }

    /** Stop immediately when gesture ownership or the foreground screen ends. */
    fun cancel() {
        recorder.cancel()
        recording = null
        beep?.release()
        beep = null
    }

    /** Post eligible audio into the same durable acceptance path as typed input. */
    fun accept(text: String?, finishVoice: Boolean = false) {
        if (sending) return
        sending = true
        error = null
        val job = scope.launch {
            try {
                val voice = if (finishVoice) recorder.finish() ?: return@launch else null
                if (repository.submit(active, text, voice)) {
                    if (text != null) {
                        draft = ""
                        composing = false
                    }
                } else {
                    error = "Wait for the pending interaction to finish."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Could not save this interaction. Try again."
            } finally {
                sending = false
            }
        }
        if (finishVoice) voiceSubmission = job
    }

    /** Start the same foreground capture for hold and accessible tap modes. */
    fun start(mode: String) {
        if (recording != null || sending || blocked) return
        error = null
        if (!recorder.start()) {
            error = "Could not start the microphone. Try again."
            return
        }
        recording = mode
        beep = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 35) }.getOrNull()
        beep?.startTone(ToneGenerator.TONE_PROP_BEEP, 100)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        when {
            granted && tapAfterPermission -> start("tap")
            granted -> error = "Microphone ready. Hold Talk to start recording."
            else -> error = "Enable microphone permission in Android settings, or use Text."
        }
        tapAfterPermission = false
    }
    val begin: (String) -> Unit = { mode ->
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) start(mode)
        else {
            tapAfterPermission = mode == "tap"
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    DisposableEffect(lifecycle, recorder) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                cancel()
                voiceSubmission?.cancel()
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose {
            lifecycle.lifecycle.removeObserver(observer)
            cancel()
            voiceSubmission?.cancel()
        }
    }
    BackHandler(composing || recording != null) {
        if (recording != null) cancel() else composing = false
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        // Fixed heading and account settings.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Hello Butler", fontFamily = FontFamily.Serif, fontSize = 26.sp, color = Ink)
            IconButton(onClick = onSettings, enabled = !sending) { Icon(Icons.Filled.Settings, "Settings", tint = Forest) }
        }
        HorizontalDivider()
        Timeline(
            messages, requests, offline, Modifier.weight(1f),
            onAction = { id, retry -> scope.launch { repository.requestAction(active, id, retry) } },
            loadOlder = { id -> repository.loadHistory(active, id) },
        )
        HorizontalDivider()

        // Keep the active interaction controls above the keyboard and navigation inset.
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            error?.let { Text(it, color = Error) }
            if (composing) {
                val focus = remember { FocusRequester() }
                OutlinedTextField(
                    value = draft, onValueChange = { if (it.length <= 10000) draft = it },
                    label = { Text("Message") }, enabled = !sending, maxLines = 5,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { composing = false }, enabled = !sending) { Text("Cancel") }
                    Button(onClick = { accept(draft) }, enabled = draft.isNotBlank() && !sending && !blocked) {
                        Text("Send")
                    }
                }
            } else {
                val enabled = !blocked && !sending && recording == null
                Row(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Keep the hold target composed while listening so its original pointer owns release.
                    TalkControl(
                        enabled = enabled,
                        listening = recording == "hold",
                        onTap = { begin("tap") },
                        onHold = { begin("hold") },
                        onRelease = { if (recording == "hold") { recording = null; beep?.release(); beep = null; accept(null, true) } },
                        onCancel = { if (recording == "hold") cancel() },
                    )
                    when (recording) {
                        "hold" -> TextButton(onClick = ::cancel) { Text("Cancel") }
                        "tap" -> {
                            TextButton(onClick = { recording = null; beep?.release(); beep = null; accept(null, true) }) { Text("Stop and Send") }
                            TextButton(onClick = ::cancel) { Text("Cancel") }
                        }
                        else -> {
                            TextButton(onClick = { begin("tap") }, enabled = enabled) { Text("Tap to talk") }
                            Button(onClick = { composing = true }, enabled = enabled) { Text("Text") }
                        }
                    }
                }
            }
        }
    }
}

/** Keep hold release tied to its initial pointer and cancel permanently when it leaves the target. */
@Composable
private fun TalkControl(
    enabled: Boolean,
    listening: Boolean,
    onTap: () -> Unit,
    onHold: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
) {
    val enabledNow by androidx.compose.runtime.rememberUpdatedState(enabled)
    val start by androidx.compose.runtime.rememberUpdatedState(onHold)
    val release by androidx.compose.runtime.rememberUpdatedState(onRelease)
    val cancel by androidx.compose.runtime.rememberUpdatedState(onCancel)
    Surface(
        shape = androidx.compose.material3.MaterialTheme.shapes.large,
        color = if (enabled || listening) Forest else Cream,
        modifier = Modifier
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!enabledNow) return@awaitEachGesture
                    down.consume()
                    start()
                    try {
                        while (true) {
                            val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                ?: break
                            val outside = pointer.position.x !in 0f..size.width.toFloat() ||
                                pointer.position.y !in 0f..size.height.toFloat()
                            if (outside) break
                            if (!pointer.pressed) {
                                pointer.consume()
                                release()
                                break
                            }
                        }
                    } finally {
                        cancel()
                    }
                }
            }
            .semantics {
                role = Role.Button
                if (!enabled && !listening) disabled()
                onClick(label = "Start recording") {
                    if (!enabled) false else { onTap(); true }
                }
            },
    ) {
        Text(
            if (listening) "Listening…" else "Talk",
            color = if (enabled || listening) Color.White else Forest,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

/** Render durable entries and attach status to their original request, with an overlay timestamp. */
@Composable
private fun Timeline(
    messages: List<LocalMessage>,
    requests: List<LocalInteraction>,
    offline: Boolean,
    modifier: Modifier,
    onAction: (String, Boolean) -> Unit,
    loadOlder: suspend (String) -> Boolean,
) {
    val requestById = requests.associateBy { it.id }
    val userIds = messages.filter { it.author == "user" }.map { it.requestId }.toSet()
    val untranscribed = requests.filter {
        it.id !in userIds && (it.status in unresolvedInteractionStates || it.status == "failed")
    }.map { LocalMessage(it.account, it.id, it.id, "user", "", it.timestamp) }
    val timeline = (messages + untranscribed).sortedWith(
        compareByDescending<LocalMessage> { it.timestamp }.thenByDescending { it.id },
    )
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var top by remember { mutableIntStateOf(0) }
    var selectedY by remember { mutableStateOf<Float?>(null) }
    var timeHeight by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var historyError by remember { mutableStateOf(false) }
    val selectedMessage = timeline.firstOrNull { it.id == selected }
    val selectionVisible = list.layoutInfo.visibleItemsInfo.any { it.key == selected }
    val tail = timeline.firstOrNull()?.id
    var previousTail by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tail) {
        if (previousTail == null || list.firstVisibleItemIndex <= 1) {
            if (tail != null) list.scrollToItem(0)
        }
        previousTail = tail
    }

    Box(modifier.fillMaxWidth().clipToBounds().onGloballyPositioned { top = it.positionInRoot().y.roundToInt() }) {
        if (timeline.isEmpty()) Text("How can I help? Choose Talk or Text.", Modifier.align(Alignment.Center))
        LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true) {
            items(timeline, key = { it.id }) { entry ->
                val request = requestById[entry.requestId].takeIf { entry.author == "user" }
                val status = when (request?.status) {
                    "failed" -> request.error ?: "Could not process this interaction."
                    "pending", "accepted", "processing", "retry" ->
                        if (offline) "Waiting for connection" else "Processing…"
                    "cancelling" -> "Cancelling…"
                    else -> null
                }
                val sender = if (entry.author == "user") "You" else "Butler"
                val alignment = if (entry.author == "user") Alignment.End else Alignment.Start
                var bubbleY by remember { mutableStateOf(0f) }
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalAlignment = alignment) {
                    Surface(
                        color = if (entry.author == "user") Forest.copy(alpha = 0.12f) else Color.White,
                        shape = androidx.compose.material3.MaterialTheme.shapes.medium,
                        modifier = Modifier.widthIn(max = 480.dp)
                            .onGloballyPositioned {
                                bubbleY = it.positionInRoot().y
                                if (entry.id == selected) selectedY = bubbleY
                            }
                            .clickable {
                                selected = if (selected == entry.id) null else entry.id
                                selectedY = bubbleY
                            }
                            .semantics {
                                contentDescription = "$sender, ${timestamp(entry.timestamp)}"
                                if (status != null) stateDescription = status
                            },
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            if (entry.text.isNotEmpty()) Text(entry.text)
                            status?.let { Text(it, color = if (request?.status == "failed") Error else Forest) }
                            if (request?.status == "failed" && request.id == requests.lastOrNull()?.id) {
                                TextButton(onClick = { onAction(request.id, true) }) { Text("Retry") }
                            } else if (request != null && request.status in unresolvedInteractionStates && request.status != "cancelling") {
                                TextButton(onClick = { onAction(request.id, false) }) { Text("Cancel") }
                            }
                        }
                    }
                }
            }
            val oldest = messages.firstOrNull { it.id != it.requestId }
            if (more && oldest != null) {
                item {
                    TextButton(enabled = !loading, onClick = {
                        scope.launch {
                            loading = true
                            try {
                                more = loadOlder(oldest.id)
                                historyError = false
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                historyError = true
                            } finally {
                                loading = false
                            }
                        }
                    }) { Text(if (historyError) "Retry older messages" else "Load older messages") }
                }
            }
        }
        if (list.firstVisibleItemIndex > 1) {
            TextButton(onClick = { scope.launch { list.animateScrollToItem(0) } }, modifier = Modifier.align(Alignment.BottomCenter)) {
                Text("Latest")
            }
        }
        if (selectedMessage != null && selectionVisible) {
            val offset = selectedY?.roundToInt()?.minus(top + timeHeight) ?: 0
            Surface(
                color = Forest,
                shape = androidx.compose.material3.MaterialTheme.shapes.small,
                modifier = Modifier.align(if (selectedMessage.author == "user") Alignment.TopEnd else Alignment.TopStart)
                    .offset { IntOffset(0, offset.coerceAtLeast(0)) }
                    .padding(horizontal = 14.dp).onSizeChanged { timeHeight = it.height },
            ) {
                Text(timestamp(selectedMessage.timestamp), Modifier.padding(4.dp), color = Color.White)
            }
        }
    }
}

/** Use the device locale and zone for visual and accessible message time. */
private fun timestamp(value: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .format(Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()))
