// Presents cached Daily Events, derived Upcoming commitments and one editor for event changes.
package com.hellobutler.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface as MaterialSurface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Keep selected-day events visible through refresh failures and expose originating context. */
@Composable
internal fun DailyEventsScreen(
    repository: ButlerRepository,
    active: AppState.Active,
    onBack: () -> Unit,
    onProfile: () -> Unit,
    onPersonalContext: () -> Unit,
    onLogout: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onOpenContext: (UpcomingOccurrence, Boolean) -> Unit,
    onSkipOccurrence: (UpcomingOccurrence) -> Unit,
) {
    val account = active.profile.id
    var selectedDateText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val selectedDate = runCatching { LocalDate.parse(selectedDateText) }.getOrElse { LocalDate.now() }
    val eventFlow = remember(account, selectedDate) { repository.events(account, selectedDate) }
    val cached by eventFlow.collectAsState(initial = null)
    val upcoming by repository.upcoming.collectAsState()
    val upcomingItems = upcoming
        ?.takeIf { it.account == account && it.day == selectedDate }
        ?.occurrences
    val errors by repository.contextErrors.collectAsState()
    val connected by repository.onlineState.collectAsState()
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<LocalDailyEvent?>(null) }
    var selectedUpcoming by remember { mutableStateOf<UpcomingOccurrence?>(null) }
    var loadComplete by remember(account, selectedDate) { mutableStateOf(false) }
    var loadFailed by remember(account, selectedDate) { mutableStateOf(false) }
    var refreshing by remember(account, selectedDate) { mutableStateOf(false) }
    var profileMenu by rememberSaveable { mutableStateOf(false) }
    var conversationOpen by rememberSaveable { mutableStateOf(false) }
    var conversationMode by rememberSaveable { mutableStateOf("text") }

    LaunchedEffect(account, selectedDate) {
        refreshing = true
        try {
            repository.refreshDailyEvents(active, selectedDate)
            loadFailed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            repository.markRefreshFailure(account)
            loadFailed = true
        } finally {
            loadComplete = true
            refreshing = false
        }
    }
    if (adding || editing != null) {
        DailyEventEditor(
            repository = repository,
            active = active,
            selectedDate = selectedDate,
            event = editing,
            onClose = { adding = false; editing = null },
        )
        return
    }

    BackHandler(enabled = conversationOpen, onBack = { conversationOpen = false })
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IdentityMark(height = 52)
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    selectedDate.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault()),
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                    fontSize = 26.sp,
                    lineHeight = 32.sp,
                    color = Ink,
                )
                Text(
                    selectedDate.format(DateTimeFormatter.ofPattern("MMMM d")),
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = Ink,
                )
            }
            IconButton(onClick = { adding = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add event", tint = Forest)
            }
            Box {
                IconButton(onClick = { profileMenu = true }) {
                    Icon(Icons.Filled.AccountCircle, contentDescription = "Profile menu", tint = Forest)
                }
                DropdownMenu(expanded = profileMenu, onDismissRequest = { profileMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Profile") },
                        leadingIcon = { Icon(Icons.Filled.AccountCircle, null) },
                        onClick = { profileMenu = false; onProfile() },
                    )
                    DropdownMenuItem(
                        text = { Text("Personal Context") },
                        leadingIcon = { Icon(Icons.Filled.MenuBook, null) },
                        onClick = { profileMenu = false; onPersonalContext() },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Log out", color = Error) },
                        leadingIcon = { Icon(Icons.Filled.Logout, null, tint = Error) },
                        onClick = { profileMenu = false; onLogout() },
                    )
                }
            }
        }
        // Keep the overlay above the event list, leaving the footer accessible.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { selectedDateText = selectedDate.minusDays(1).toString() }) {
                        Text("Previous")
                    }
                    Text(
                        selectedDate.format(
                            DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(Locale.getDefault()),
                        ),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    TextButton(onClick = { selectedDateText = selectedDate.plusDays(1).toString() }) {
                        Text("Next")
                    }
                }
                if (!connected || active.offline) Text("Offline · Showing saved events", color = Amber)
                else errors[account]?.let { Text(it, color = Error) }
                TextButton(enabled = !refreshing, onClick = {
                    refreshing = true
                    scope.launch {
                        try {
                            repository.refreshDailyEvents(active, selectedDate)
                            loadFailed = false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            repository.markRefreshFailure(account)
                            loadFailed = true
                        } finally {
                            loadComplete = true
                            refreshing = false
                        }
                    }
                }) { Text(if (refreshing) "Refreshing…" else "Refresh") }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (cached == null || (!loadComplete && cached.orEmpty().isEmpty())) {
                        item { Text("Loading events…") }
                    } else {
                        val timed = cached.orEmpty().filter { it.startTime != null }
                            .sortedWith(compareBy<LocalDailyEvent> { it.startTime }.thenBy { it.serverId ?: it.localId })
                        val anytime = cached.orEmpty().filter { it.startTime == null }
                            .sortedWith(compareBy<LocalDailyEvent> { it.title.orEmpty() }.thenBy { it.serverId ?: it.localId })
                        val allEvents = timed + anytime
                        val completed = allEvents.count { it.achievement == "completed" }
                        item {
                            Column(Modifier.padding(top = 4.dp, bottom = 8.dp)) {
                                Text(
                                    "Your day",
                                    style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                                    color = Ink,
                                )
                                Text(
                                    "$completed of ${allEvents.size} complete",
                                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                                    color = Forest,
                                )
                            }
                        }
                        if (timed.isEmpty() && anytime.isEmpty()) {
                            item {
                                Text(
                                    if (loadFailed) "Could not load events for this date. Try Refresh."
                                    else "A clear day\n\nNothing is planned yet. Add an event or ask Butler to help organize your day.",
                                )
                            }
                        }
                        items(timed, key = { it.localId }) { event ->
                            DailyEventRow(
                                event,
                                onEdit = { editing = event },
                                onAchievement = { value ->
                                    scope.launch {
                                        try {
                                            repository.correctAchievement(active, event, value)
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            repository.markRefreshFailure(account)
                                        }
                                    }
                                },
                            )
                        }
                        if (anytime.isNotEmpty()) item { Text("Anytime", color = Forest) }
                        items(anytime, key = { it.localId }) { event ->
                            DailyEventRow(
                                event,
                                onEdit = { editing = event },
                                onAchievement = { value ->
                                    scope.launch {
                                        try {
                                            repository.correctAchievement(active, event, value)
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            repository.markRefreshFailure(account)
                                        }
                                    }
                                },
                            )
                        }
                        item {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            Text("Upcoming", color = Forest)
                        }
                        if (upcomingItems == null) item { Text("Upcoming commitments are unavailable until refreshed.") }
                        else if (upcomingItems.isEmpty()) item { Text("No upcoming commitments.") }
                        items(upcomingItems.orEmpty(), key = { "${it.record.id}-${it.occurrenceDate}" }) { occurrence ->
                            val value = occurrence.record.value
                            if (value != null) {
                                Column(Modifier.fillMaxWidth().clickable { selectedUpcoming = occurrence }.padding(8.dp)) {
                                    Text(value.content)
                                    val ongoing = value.startDate != null &&
                                            value.startDate < occurrence.occurrenceDate &&
                                            (value.endDate == null || value.endDate >= occurrence.occurrenceDate)
                                    Text(
                                        "${occurrence.occurrenceDate}" +
                                                (if (ongoing) " · Ongoing" else "") +
                                                " · ${value.category.replace('_', ' ')}",
                                        color = Forest,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (conversationOpen) {
                Box(
                    Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 8.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    MaterialSurface(
                        modifier = Modifier.fillMaxWidth().fillMaxSize(0.88f),
                        shape = RoundedCornerShape(28.dp),
                        color = Surface,
                        tonalElevation = 4.dp,
                    ) {
                        ConversationScreen(
                            repository = repository,
                            active = active,
                            onSettings = onProfile,
                            onDailyEvents = { conversationOpen = false },
                            onClose = { conversationOpen = false },
                            initialTextMode = conversationMode == "text",
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    conversationMode = "talk"
                    conversationOpen = true
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .border(1.dp, SubtleBorder, RoundedCornerShape(18.dp)),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Surface, contentColor = Ink),
            ) {
                Icon(Icons.Filled.Mic, contentDescription = null, tint = Forest, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text("Talk")
            }
            Button(
                onClick = {
                    conversationMode = "text"
                    conversationOpen = true
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .border(1.dp, SubtleBorder, RoundedCornerShape(18.dp)),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Surface, contentColor = Ink),
            ) {
                Icon(Icons.Filled.Keyboard, contentDescription = null, tint = Forest, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text("Text")
            }
        }
    }
    selectedUpcoming?.let { occurrence ->
        AlertDialog(
            onDismissRequest = { selectedUpcoming = null },
            title = { Text("Edit upcoming commitment") },
            text = {
                Column {
                    Text("Choose whether this change applies once or to the recurring series.")
                    TextButton(onClick = {
                        selectedUpcoming = null
                        onSkipOccurrence(occurrence)
                    }) { Text("Skip this occurrence") }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    selectedUpcoming = null
                    onOpenContext(occurrence, true)
                }) { Text("Entire series") }
            },
            confirmButton = {
                TextButton(onClick = {
                    selectedUpcoming = null
                    onOpenContext(occurrence, false)
                }) { Text("This occurrence") }
            },
        )
    }
}

@Composable
private fun DailyEventRow(
    event: LocalDailyEvent,
    onEdit: () -> Unit,
    onAchievement: (String) -> Unit,
) {
    val accent = when {
        event.lifecycle == "cancelled" -> Outline
        event.problem != null -> Error
        event.operationId != null -> Amber
        event.achievement == "completed" -> Forest
        else -> if (event.localDate == LocalDate.now().toString()) Amber else Forest
    }
    val time = event.startTime?.let { start ->
        "${if (event.precision == "approximate") "~" else ""}$start" +
                event.endTime?.let { "–$it" }.orEmpty()
    } ?: "Anytime"
    MaterialSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = if (event.achievement == "completed") PrimaryContainer else Surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, SubtleBorder),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MaterialSurface(
                modifier = Modifier.width(4.dp).heightIn(min = 64.dp),
                shape = RoundedCornerShape(2.dp),
                color = accent,
            ) {}
            Column(Modifier.weight(1f)) {
                Text(time, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = Forest)
                Text(event.title.orEmpty(), style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                event.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                }
                val status = when {
                    event.lifecycle == "cancelled" -> "Cancelled"
                    event.problem != null -> "Conflict"
                    event.operationId != null -> "Pending sync"
                    event.achievement == "completed" -> "Completed"
                    event.achievement == "not_completed" -> "Not completed"
                    else -> null
                }
                status?.let { Text(it, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = if (it == "Conflict") Error else Forest) }
            }
            IconButton(onClick = onEdit) {
                androidx.compose.material3.Icon(Icons.Filled.MenuBook, contentDescription = "Configure ${event.title}", tint = Forest)
            }
        }
    }
}
