// Presents cached Daily Events, derived Upcoming commitments and one editor for event changes.
package com.hellobutler.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.NightsStay
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as MaterialSurface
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
                Box(
                    Modifier.size(54.dp).background(PrimaryContainer, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    IdentityMark(height = 44, width = 46)
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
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

            LazyColumn(
                state = eventListState,
                contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Your day", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                        cached?.let { events ->
                            val completed = events.count { it.achievement == "completed" }
                            Text("$completed of ${events.size} complete", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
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
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HorizontalDivider(Modifier.weight(1f), color = Forest)
                            Text(
                                "Upcoming",
                                Modifier.background(PrimaryContainer, CircleShape)
                                    .padding(horizontal = 14.dp, vertical = 4.dp),
                                color = Forest,
                                style = MaterialTheme.typography.labelLarge,
                            )
                            HorizontalDivider(Modifier.weight(1f), color = Forest)
                        }
                    }
                    if (upcomingItems == null) item { Text("Upcoming commitments are unavailable until refreshed.") }
                    else if (upcomingItems.isEmpty()) item { Text("No upcoming commitments.") }
                    items(upcomingItems.orEmpty(), key = { "${it.record.id}-${it.occurrenceDate}" }) { occurrence ->
                        val value = occurrence.record.value
                        if (value != null) {
                            UpcomingEventRow(value, upcomingDate(value, occurrence.occurrenceDate, selectedDate)) {
                                selectedUpcoming = occurrence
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

private val dayTimeFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

/** Show the scheduled time and actual status with the matching card treatment. */
@Composable
private fun DailyEventRow(
    event: LocalDailyEvent,
    localTime: LocalTime,
    current: Boolean,
    onEdit: () -> Unit,
) {
    val time = event.startTime?.let(LocalTime::parse)
    val end = event.endTime?.let(LocalTime::parse)
    val completed = event.achievement == "completed" && event.lifecycle != "cancelled"
    val now = current && !completed
    val accent = when {
        event.lifecycle == "cancelled" -> Outline
        completed -> Forest
        now -> Amber
        time != null && (end ?: time) < localTime -> Outline
        else -> Forest
    }
    val (icon, category) = activityStyle(event.title.orEmpty())
    val status = when {
        event.lifecycle == "cancelled" -> "Cancelled"
        event.achievement == "not_completed" -> "Not completed"
        event.achievement == "unknown" -> "Not recorded"
        event.classification == "assistance" && !completed -> "Delivery not recorded"
        else -> null
    }
    val description = event.description?.takeIf(String::isNotBlank)
    MaterialSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = if (now) AmberSurface else Surface,
        border = BorderStroke(1.dp, if (now) AmberSurface else SubtleBorder),
    ) {
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(5.dp).fillMaxHeight().background(accent))
            Column(Modifier.width(74.dp).padding(start = 9.dp, end = 3.dp)) {
                Text(
                    time?.let { (if (event.precision == "approximate") "~" else "") + it.format(dayTimeFormat) }
                        ?: "Anytime",
                    style = MaterialTheme.typography.labelLarge,
                )
                end?.let { Text(it.format(dayTimeFormat), style = MaterialTheme.typography.bodySmall) }
            }
            Icon(icon, null, Modifier.size(19.dp), tint = if (now) AmberInk else Forest)
            Column(Modifier.weight(1f).padding(start = 10.dp, top = 7.dp, bottom = 7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        event.title.orEmpty(),
                        modifier = if (completed) Modifier.weight(1f, fill = false) else Modifier,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (completed) Icon(Icons.Outlined.CheckCircle, "Completed", Modifier.size(15.dp), tint = Forest)
                }
                (description ?: category ?: status)?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (status != null && (description != null || category != null)) {
                    Text(status, style = MaterialTheme.typography.bodySmall, color = Forest)
                }
                if (event.problem != null) Text("Review sync", color = Error, style = MaterialTheme.typography.bodySmall)
                else if (event.operationId != null) Text("Pending sync", color = Forest, style = MaterialTheme.typography.bodySmall)
            }
            if (now) {
                Text(
                    "Now",
                    Modifier.padding(start = 4.dp).background(SecondaryContainer, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    color = AmberInk,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            IconButton(onClick = onEdit, modifier = Modifier.width(40.dp)) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Configure ${event.title}", tint = Ink)
            }
        }
    }
}

/** Choose a visual cue for familiar activity names without changing the stored event. */
private fun activityStyle(title: String): Pair<ImageVector, String?> {
    val words = title.lowercase(Locale.ROOT).split(Regex("[^a-z]+"))
    return when {
        "brief" in words && "morning" in words -> Icons.Outlined.LightMode to "Morning brief"
        "night" in words && "summary" in words -> Icons.Outlined.NightsStay to "Good night summary"
        words.any { it in setOf("exercise", "workout", "gym") } -> Icons.Outlined.FitnessCenter to "Exercise"
        words.any { it in setOf("breakfast", "lunch", "dinner", "meal") } -> Icons.Outlined.Restaurant to "Meal"
        words.any { it in setOf("work", "project") } -> Icons.Outlined.WorkOutline to "Work"
        "reminder" in words -> Icons.Outlined.Notifications to "Reminder"
        else -> Icons.Outlined.CalendarToday to null
    }
}

/** Keep Upcoming commitments in the same columns and preserve their occurrence editor. */
@Composable
private fun UpcomingEventRow(value: ContextValue, date: String, onEdit: () -> Unit) {
    MaterialSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = AmberSurface,
        onClick = onEdit,
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.widthIn(min = 81.dp, max = 94.dp).padding(start = 12.dp, end = 5.dp)) {
                Text(date, style = MaterialTheme.typography.labelLarge, color = AmberInk)
                value.localTime?.let {
                    Text(LocalTime.parse(it).format(dayTimeFormat), style = MaterialTheme.typography.labelLarge)
                }
            }
            Icon(Icons.Outlined.CalendarToday, null, Modifier.size(18.dp), tint = AmberInk)
            Column(Modifier.weight(1f).padding(start = 10.dp, top = 7.dp, bottom = 7.dp)) {
                Text(value.content, style = MaterialTheme.typography.titleMedium)
                if (!value.weekdays.isNullOrEmpty()) Text("Weekly commitment", style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = onEdit, modifier = Modifier.width(40.dp)) {
                Icon(Icons.Filled.MoreVert, "Configure upcoming commitment", tint = Ink)
            }
        }
    }
}
