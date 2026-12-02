// Presents cached Daily Events, derived Upcoming commitments and one editor for event changes.
package com.hellobutler.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface as MaterialSurface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.automirrored.filled.Logout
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
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.LocalTime
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Keep today's cached events visible through refresh failures and link Upcoming to its context. */
@Composable
internal fun DailyEventsScreen(
    repository: ButlerRepository,
    active: AppState.Active,
    onProfile: () -> Unit,
    onPersonalContext: () -> Unit,
    onLogout: () -> Unit,
    onOpenContext: (UpcomingOccurrence, Boolean) -> Unit,
    onSkipOccurrence: (UpcomingOccurrence) -> Unit,
) {
    val account = active.profile.id
    val zone = active.profile.localZone()
    var now by remember(zone) { mutableStateOf(ZonedDateTime.now(zone)) }
    LaunchedEffect(zone) {
        while (true) {
            now = ZonedDateTime.now(zone)
            delay(1000L * (60 - now.second))
        }
    }
    val selectedDate = now.toLocalDate()
    val localTime = now.toLocalTime()
    val eventFlow = remember(account, selectedDate) { repository.events(account, selectedDate) }
    val cached by eventFlow.collectAsState(initial = null)
    val upcoming by repository.upcoming.collectAsState()
    val upcomingItems = upcoming
        ?.takeIf { it.account == account && it.day == selectedDate }
        ?.occurrences
        ?.filter { occurrence ->
            occurrence.record.value?.let {
                it.category == "commitment" || it.startDate != null || it.endDate != null
            } == true
        }
        ?.distinctBy { occurrence ->
            val value = occurrence.record.value
            val range = value != null && value.startDate != null && value.endDate != null &&
                value.startDate != value.endDate && value.weekdays.isNullOrEmpty()
            occurrence.record.id to occurrence.occurrenceDate.takeUnless { range }
        }
    val errors by repository.contextErrors.collectAsState()
    val connected by repository.onlineState.collectAsState()
    val scope = rememberCoroutineScope()
    val eventListState = rememberLazyListState()
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<LocalDailyEvent?>(null) }
    var selectedUpcoming by remember { mutableStateOf<UpcomingOccurrence?>(null) }
    var loadComplete by remember(account, selectedDate) { mutableStateOf(false) }
    var loadFailed by remember(account, selectedDate) { mutableStateOf(false) }
    var refreshing by remember(account, selectedDate) { mutableStateOf(false) }
    var profileMenu by rememberSaveable { mutableStateOf(false) }
    var conversationDraft by rememberSaveable { mutableStateOf("") }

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

    ConversationScreen(
        repository, active, conversationDraft, { conversationDraft = it },
        header = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IdentityMark(height = 40)
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(
                        selectedDate.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Ink,
                    )
                    Text(
                        selectedDate.format(DateTimeFormatter.ofPattern("MMMM d", Locale.ENGLISH)),
                        style = MaterialTheme.typography.bodyMedium,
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
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, null) },
                            onClick = { profileMenu = false; onPersonalContext() },
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Log out", color = Error) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, null, tint = Error) },
                            onClick = { profileMenu = false; onLogout() },
                        )
                    }
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            if (!connected || active.offline) Text("Offline · Showing saved events", color = Amber)
            else errors[account]?.let { Text(it, color = Error) }
            if (loadFailed || errors[account] != null || !connected || active.offline) {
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
            }

            LazyColumn(state = eventListState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cached == null || (!loadComplete && cached.orEmpty().isEmpty())) {
                    item { Text("Loading events…") }
                } else {
                    val timed = cached.orEmpty().filter { it.startTime != null }
                        .sortedWith(compareBy<LocalDailyEvent> { it.startTime }.thenBy { it.serverId ?: it.localId })
                    val anytime = cached.orEmpty().filter { it.startTime == null }
                        .sortedWith(compareBy<LocalDailyEvent> { it.title.orEmpty() }.thenBy { it.serverId ?: it.localId })
                    val current = timed.lastOrNull { event ->
                        val start = event.startTime?.let(LocalTime::parse)
                        val end = event.endTime?.let(LocalTime::parse)
                        event.lifecycle == "active" && start != null &&
                            localTime >= start && (end?.let { localTime < it } ?:
                                (localTime.toSecondOfDay() - start.toSecondOfDay() < 60))
                    }
                    item {
                        Text("Your day", style = MaterialTheme.typography.headlineMedium,
                            modifier = Modifier.padding(vertical = 4.dp))
                    }
                    if (timed.isEmpty() && anytime.isEmpty()) {
                        item {
                            Text(
                                if (loadFailed) "Could not load today’s events. Try Refresh."
                                else "No events today.",
                            )
                        }
                    }
                    items(timed, key = { it.localId }) { event ->
                        DailyEventRow(event, localTime, event.localId == current?.localId) { editing = event }
                    }
                    if (anytime.isNotEmpty()) item { Text("Anytime", color = Forest) }
                    items(anytime, key = { it.localId }) { event ->
                        DailyEventRow(event, localTime, false) { editing = event }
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
                            MaterialSurface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.small,
                                color = Surface,
                                border = androidx.compose.foundation.BorderStroke(1.dp, SubtleBorder),
                                onClick = { selectedUpcoming = occurrence },
                            ) {
                                Text(
                                    "${upcomingDate(value, occurrence.occurrenceDate, selectedDate)} — ${value.content}",
                                    modifier = Modifier.heightIn(min = 48.dp).padding(12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    selectedUpcoming?.let { occurrence ->
        AlertDialog(
            onDismissRequest = { selectedUpcoming = null },
            title = { Text("Edit upcoming commitment") },
            text = {
                Column {
                    Text("Change the occurrence on ${occurrence.occurrenceDate} or edit the full commitment.")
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

/** Format the projected date or uninterrupted date range using the account's local day. */
private fun upcomingDate(value: ContextValue, day: String, today: LocalDate): String {
    val occurrence = LocalDate.parse(day)
    val start = value.startDate?.let(LocalDate::parse)
    val end = value.endDate?.let(LocalDate::parse)
    val shortDate = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
    if (start != null && end != null && start != end && value.weekdays.isNullOrEmpty()) {
        return "From ${start.format(shortDate)} to ${end.format(shortDate)}"
    }
    return when {
        occurrence == today.plusDays(1) -> "Tomorrow"
        occurrence.isAfter(today) && occurrence <= today.plusDays(7) ->
            "Next ${occurrence.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH))}"
        else -> occurrence.format(shortDate)
    }
}

/** Show the scheduled time and actual status, using the accent only as a visual cue. */
@Composable
private fun DailyEventRow(
    event: LocalDailyEvent,
    localTime: LocalTime,
    current: Boolean,
    onEdit: () -> Unit,
) {
    val time = event.startTime?.let(LocalTime::parse)
    val end = event.endTime?.let(LocalTime::parse)
    val accent = when {
        event.lifecycle == "cancelled" -> Outline
        current -> Amber
        event.achievement == "completed" -> Forest
        time != null && (end ?: time) < localTime -> Outline
        else -> Forest
    }
    val formatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    MaterialSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = Surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, SubtleBorder),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MaterialSurface(Modifier.width(4.dp).heightIn(min = 52.dp),
                shape = RoundedCornerShape(2.dp), color = accent) {}
            Column(Modifier.width(56.dp)) {
                Text(time?.let {
                    (if (event.precision == "approximate") "~" else "") + it.format(formatter)
                } ?: "Anytime", style = MaterialTheme.typography.bodyMedium, color = Forest)
                end?.let { Text(it.format(formatter), style = MaterialTheme.typography.bodyMedium) }
            }
            Column(Modifier.weight(1f)) {
                Text(event.title.orEmpty(), style = MaterialTheme.typography.titleMedium)
                event.description?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
                val status = when {
                    event.lifecycle == "cancelled" -> "Cancelled"
                    event.achievement == "completed" -> "Completed"
                    event.achievement == "not_completed" -> "Not completed"
                    event.achievement == "unknown" -> "Not recorded"
                    event.classification == "assistance" -> "Delivery not recorded"
                    else -> null
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Forest) }
                if (event.problem != null) Text("Review sync", color = Error)
                else if (event.operationId != null) Text("Pending sync", color = Forest)
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Configure ${event.title}", tint = Forest)
            }
        }
    }
}
