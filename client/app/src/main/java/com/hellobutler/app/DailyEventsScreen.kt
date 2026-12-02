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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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

    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Daily Events", color = Forest)
            TextButton(onClick = { adding = true }) { Text("Add") }
        }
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
                item { Text(if (selectedDate == LocalDate.now()) "Today" else "Events", color = Forest) }
                if (timed.isEmpty() && anytime.isEmpty()) {
                    item {
                        Text(
                            if (loadFailed) "Could not load events for this date. Try Refresh."
                            else "No events for this date. Add an event to get started.",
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
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                val time = event.startTime?.let { start ->
                    "${if (event.precision == "approximate") "~" else ""}$start" +
                        event.endTime?.let { "–$it" }.orEmpty()
                } ?: "Anytime"
                Text(time, color = Forest)
                Text(event.title.orEmpty())
                event.description?.takeIf { it.isNotBlank() }?.let { Text(it) }
                event.reminderLeadMinutes?.let { Text("Reminder · $it min before", color = Forest) }
                if (event.lifecycle == "cancelled") Text("Cancelled", color = Amber)
                if (event.operationId != null) Text("Pending sync", color = Amber)
                event.problem?.let { Text("Conflict · $it", color = Error) }
            }
            TextButton(onClick = onEdit) { Text("Configure") }
        }
        if (event.classification == "achievable") {
            Text("Achievement · ${event.achievement ?: "unknown"}")
            Row {
                TextButton(onClick = { onAchievement("completed") }) { Text("Completed") }
                TextButton(onClick = { onAchievement("not_completed") }) { Text("Not completed") }
                TextButton(onClick = { onAchievement("unknown") }) { Text("Unknown") }
            }
        }
        HorizontalDivider()
    }
}
