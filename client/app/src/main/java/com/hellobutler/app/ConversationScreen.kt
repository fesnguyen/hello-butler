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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** Keep conversation visible above the composer and reserve one foreground recorder for Talk. */
@Composable
internal fun ConversationScreen(
    repository: ButlerRepository,
    active: AppState.Active,
    draft: String,
    onDraftChange: (String) -> Unit,
    header: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val recorder = remember { TalkRecorder(scope) }
    var open by rememberSaveable { mutableStateOf(false) }
    var textFocus by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var recording by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var voiceSubmission by remember { mutableStateOf<Job?>(null) }
    var tapAfterPermission by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var beep by remember { mutableStateOf<ToneGenerator?>(null) }
    val account = active.profile.id
    val messages by remember(account) { repository.messages(account) }.collectAsState(emptyList())
    val requests by remember(account) { repository.interactions(account) }.collectAsState(emptyList())
    val eventBlocks by remember(account) { repository.eventTimeline(account) }.collectAsState(emptyList())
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
                        onDraftChange("")
                        focusManager.clearFocus()
                        keyboard?.hide()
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
    /** Dismiss the overlay while retaining this session's composer and accepted requests. */
    fun close() {
        textFocus = 0
        cancel()
        keyboard?.hide()
        open = false
    }
    BackHandler(enabled = open && !sending, onBack = ::close)

    Column(Modifier.fillMaxSize().imePadding()) {
        header()
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            content()
            if (open) {
                Surface(
                    modifier = Modifier.fillMaxWidth().fillMaxSize(0.88f),
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = com.hellobutler.app.Surface,
                    shadowElevation = 6.dp,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Conversation", style = MaterialTheme.typography.headlineMedium)
                            IconButton(onClick = ::close, enabled = !sending) {
                                Icon(Icons.Filled.Close, "Close conversation", tint = Ink)
                            }
                        }
                        HorizontalDivider()
                        Timeline(
                            messages, requests, eventBlocks, offline, active.profile.localZone(),
                            Modifier.weight(1f),
                            onAction = { id, retry -> scope.launch { repository.requestAction(active, id, retry) } },
                            onAchievement = { event, value ->
                                scope.launch { repository.correctAchievement(active, event, value) }
                            },
                            loadOlder = { id -> repository.loadHistory(active, id) },
                        )
                        HorizontalDivider()
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            error?.let { Text(it, color = Error) }
                            if (recording != null) Text("Listening…", color = Forest)
                            if (recording == "tap") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = ::cancel) { Text("Cancel") }
                                    Button(onClick = {
                                        recording = null
                                        beep?.release()
                                        beep = null
                                        accept(null, true)
                                    }) { Text("Stop and Send") }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = draft,
                                    onValueChange = { if (it.length <= 10000) onDraftChange(it) },
                                    label = { Text("Message") },
                                    enabled = !sending && recording == null,
                                    maxLines = 4,
                                    modifier = Modifier.weight(1f).focusRequester(focus),
                                )
                                Button(onClick = { accept(draft) },
                                    enabled = draft.isNotBlank() && !sending && !blocked && recording == null) {
                                    Text("Send")
                                }
                            }
                            LaunchedEffect(textFocus) {
                                if (textFocus > 0 && recording == null) {
                                    focus.requestFocus()
                                    keyboard?.show()
                                }
                            }
                        }
                    }
                }
            }
        }
        // The footer owns the pointer for the entire hold, including when the overlay opens.
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val canRecord = !blocked && !sending && recording == null
            TalkControl(
                enabled = canRecord,
                listening = recording == "hold",
                onTap = {
                    open = true
                    keyboard?.hide()
                    begin("tap")
                },
                onHold = {
                    open = true
                    begin("hold")
                },
                onRelease = {
                    if (recording == "hold") {
                        recording = null
                        beep?.release()
                        beep = null
                        accept(null, true)
                    }
                },
                onCancel = { if (recording == "hold") cancel() },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            )
            OutlinedButton(
                onClick = { open = true; textFocus++ },
                enabled = !sending && recording == null,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                border = BorderStroke(1.dp, SubtleBorder),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = com.hellobutler.app.Surface, contentColor = Forest,
                ),
            ) {
                Icon(Icons.Filled.Dialpad, null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text("Text")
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
    modifier: Modifier = Modifier,
) {
    val enabledNow by androidx.compose.runtime.rememberUpdatedState(enabled)
    val start by androidx.compose.runtime.rememberUpdatedState(onHold)
    val release by androidx.compose.runtime.rememberUpdatedState(onRelease)
    val cancel by androidx.compose.runtime.rememberUpdatedState(onCancel)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (listening) PrimaryContainer else com.hellobutler.app.Surface,
        border = BorderStroke(1.dp, SubtleBorder),
        modifier = modifier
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
                if (listening) stateDescription = "Listening"
                onClick(label = "Start recording") {
                    if (!enabled) false else { onTap(); true }
                }
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Mic, null, tint = Forest, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text("Talk", color = Forest, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Render durable entries and attach status to their original request, with an overlay timestamp. */
private data class TimelineEntry(
    val id: String,
    val timestamp: Long,
    val message: LocalMessage? = null,
    val event: LocalDailyEvent? = null,
    val tieBreaker: String = id,
)

@Composable
private fun Timeline(
    messages: List<LocalMessage>,
    requests: List<LocalInteraction>,
    events: List<LocalDailyEvent>,
    offline: Boolean,
    zone: ZoneId,
    modifier: Modifier,
    onAction: (String, Boolean) -> Unit,
    onAchievement: (LocalDailyEvent, String) -> Unit,
    loadOlder: suspend (String) -> Boolean,
) {
    val requestById = requests.associateBy { it.id }
    val userIds = messages.filter { it.author == "user" }.map { it.requestId }.toSet()
    val untranscribed = requests.filter {
        it.id !in userIds && (it.status in unresolvedInteractionStates || it.status == "failed")
    }.map { LocalMessage(it.account, it.id, it.id, "user", "", it.timestamp) }
    val timeline = ((messages + untranscribed).map {
        TimelineEntry(it.id, it.timestamp, message = it)
    } + events.map {
        TimelineEntry(
            "event-${it.localId}",
            eventTimelineTime(it, zone),
            event = it,
            tieBreaker = it.serverId ?: it.localId,
        )
    }).sortedWith(
        compareByDescending<TimelineEntry> { it.timestamp }.thenByDescending { it.tieBreaker },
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
    val selectedEntry = timeline.firstOrNull { it.id == selected }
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
            items(timeline, key = { it.id }) { timelineEntry ->
                val event = timelineEntry.event
                if (event != null) {
                    val title = event.title.orEmpty()
                    val eventTime = event.startTime?.let { start ->
                        "${if (event.precision == "approximate") "~" else ""}$start" +
                            event.endTime?.let { "–$it" }.orEmpty()
                    } ?: "Anytime"
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        Surface(
                            color = Color.White,
                            shape = androidx.compose.material3.MaterialTheme.shapes.medium,
                            modifier = Modifier.widthIn(max = 480.dp)
                                .onGloballyPositioned {
                                    if (selected == timelineEntry.id) selectedY = it.positionInRoot().y
                                }
                                .clickable {
                                    selected = if (selected == timelineEntry.id) null else timelineEntry.id
                                }.semantics {
                                contentDescription = "Daily event, $title, $eventTime, ${event.localDate}"
                                stateDescription = when {
                                    event.lifecycle == "cancelled" -> "Cancelled"
                                    event.operationId != null -> "Pending sync"
                                    else -> event.achievement ?: "Unknown achievement"
                                }
                            },
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text(event.localDate, color = Forest)
                                Text("$eventTime · $title")
                                event.description?.takeIf { it.isNotBlank() }?.let { Text(it) }
                                if (event.lifecycle == "cancelled") Text("Cancelled", color = Amber)
                                event.problem?.let { Text("Needs review · $it", color = Error) }
                                if (event.classification == "achievable") {
                                    Text("Achievement · ${event.achievement ?: "unknown"}")
                                    Row {
                                        TextButton(onClick = { onAchievement(event, "completed") }) {
                                            Text("Completed")
                                        }
                                        TextButton(onClick = { onAchievement(event, "not_completed") }) {
                                            Text("Not completed")
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val entry = checkNotNull(timelineEntry.message)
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
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalAlignment = alignment,
                    ) {
                        Surface(
                            color = if (entry.author == "user") PrimaryContainer else SurfaceVariant,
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
                                    contentDescription = "$sender, ${timestamp(entry.timestamp, zone)}"
                                    if (status != null) stateDescription = status
                                },
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                if (entry.text.isNotEmpty()) Text(entry.text)
                                status?.let { Text(it, color = if (request?.status == "failed") Error else Forest) }
                                if (request?.status == "failed" && request.id == requests.lastOrNull()?.id) {
                                    TextButton(onClick = { onAction(request.id, true) }) { Text("Retry") }
                                } else if (
                                    request != null &&
                                    request.status in unresolvedInteractionStates &&
                                    request.status != "cancelling"
                                ) {
                                    TextButton(onClick = { onAction(request.id, false) }) { Text("Cancel") }
                                }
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
        if (selectedEntry != null && selectionVisible) {
            val offset = selectedY?.roundToInt()?.minus(top + timeHeight) ?: 0
            Surface(
                color = Forest,
                shape = androidx.compose.material3.MaterialTheme.shapes.small,
                modifier = Modifier.align(
                    if (selectedEntry.message?.author == "user") Alignment.TopEnd else Alignment.TopStart,
                )
                    .offset { IntOffset(0, offset.coerceAtLeast(0)) }
                    .padding(horizontal = 14.dp).onSizeChanged { timeHeight = it.height },
            ) {
                Text(timestamp(selectedEntry.timestamp, zone), Modifier.padding(4.dp), color = Color.White)
            }
        }
    }
}

/** Display visual and accessible message times in the accepted profile timezone. */
private fun timestamp(value: Long, zone: ZoneId): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .format(Instant.ofEpochMilli(value).atZone(zone))

/** Place event projections by their scheduled local date and time, with Anytime last that day. */
private fun eventTimelineTime(event: LocalDailyEvent, zone: ZoneId): Long {
    val day = runCatching { LocalDate.parse(event.localDate) }.getOrElse { return event.updatedAt }
    val time = event.startTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        ?: LocalTime.MAX
    return day.atTime(time).atZone(zone).toInstant().toEpochMilli()
}
