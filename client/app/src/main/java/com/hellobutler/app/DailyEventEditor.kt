// Edits one Daily Event and preserves a draft until local persistence succeeds.
package com.hellobutler.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

/** Edit one event with localized pickers, text alternatives and durable draft-preserving saves. */
@Composable
internal fun DailyEventEditor(
    repository: ButlerRepository,
    active: AppState.Active,
    selectedDate: LocalDate,
    event: LocalDailyEvent?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val original = remember(event) { event?.draft() ?: DailyEventDraft("", localDate = selectedDate.toString()) }
    val scope = rememberCoroutineScope()
    var title by rememberSaveable(event?.localId) { mutableStateOf(original.title) }
    var description by rememberSaveable(event?.localId) { mutableStateOf(original.description.orEmpty()) }
    var date by rememberSaveable(event?.localId) { mutableStateOf(original.localDate) }
    var start by rememberSaveable(event?.localId) { mutableStateOf(original.startTime.orEmpty()) }
    var end by rememberSaveable(event?.localId) { mutableStateOf(original.endTime.orEmpty()) }
    var duration by rememberSaveable(event?.localId) { mutableStateOf("") }
    var useDuration by rememberSaveable(event?.localId) { mutableStateOf(false) }
    var precision by rememberSaveable(event?.localId) { mutableStateOf(original.precision) }
    var flexibility by rememberSaveable(event?.localId) { mutableStateOf(original.flexibility) }
    var classification by rememberSaveable(event?.localId) { mutableStateOf(original.classification) }
    var reminder by rememberSaveable(event?.localId) { mutableStateOf(original.reminderEnabled) }
    var lead by rememberSaveable(event?.localId) { mutableStateOf((original.reminderLeadMinutes ?: 5).toString()) }
    var allowOverlap by rememberSaveable(event?.localId) { mutableStateOf(original.allowOverlap) }
    var authorizeFixed by rememberSaveable(event?.localId) { mutableStateOf(false) }
    var error by rememberSaveable(event?.localId) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmation by rememberSaveable(event?.localId) { mutableStateOf<String?>(null) }

    val originalDraft = original
    val editable = event?.lifecycle != "cancelled" && event?.lifecycle != "deleted"
    val selectedEnd = if (!useDuration) end.trim().takeIf { it.isNotEmpty() } else {
        val minutes = duration.toIntOrNull()
        val begin = runCatching { LocalTime.parse(start) }.getOrNull()
        if (minutes == null || begin == null || minutes < 1) null
        else runCatching { begin.plusMinutes(minutes.toLong()).takeIf { it > begin }?.toString() }.getOrNull()
    }
    val draft = DailyEventDraft(
        title = title.trim(),
        description = description.trim().takeIf { it.isNotEmpty() },
        localDate = date.trim(),
        startTime = start.trim().takeIf { it.isNotEmpty() },
        endTime = selectedEnd,
        precision = precision,
        flexibility = flexibility,
        classification = if (event == null) classification else original.classification,
        reminderEnabled = reminder,
        reminderLeadMinutes = if (reminder) lead.toIntOrNull() ?: 5 else null,
        achievement = original.achievement,
        allowOverlap = allowOverlap,
        authorizeFixedChange = authorizeFixed,
    )
    val dirty = draft.copy(achievement = original.achievement) != originalDraft
    fun closeOrConfirm() {
        if (saving) return
        if (dirty) confirmation = "discard" else onClose()
    }
    BackHandler(onBack = ::closeOrConfirm)

    fun validate(): String? {
        if (draft.title.isBlank()) return "Enter a title."
        val parsedDate = runCatching { LocalDate.parse(draft.localDate) }.getOrNull()
            ?: return "Enter a valid local date."
        if (parsedDate.year !in 1900..2200) return "Enter a valid local date."
        val parsedStart = draft.startTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        if (draft.startTime != null && parsedStart == null) return "Enter a start time as HH:MM."
        if (draft.endTime != null) {
            val parsedEnd = runCatching { LocalTime.parse(draft.endTime) }.getOrNull()
                ?: return "Enter an end time as HH:MM."
            if (parsedStart == null || parsedEnd <= parsedStart) return "End time must follow the start on the same day."
        }
        if (reminder && parsedStart == null) return "A reminder needs a start time."
        if (reminder && precision != "exact") return "A reminder needs an exact start time."
        if (reminder && (lead.toIntOrNull() ?: 0) < 5) return "Reminder lead must be at least five minutes."
        if (useDuration && (duration.toIntOrNull() == null || duration.toInt() !in 1..1439)) {
            return "Enter a duration between 1 and 1439 minutes."
        }
        if (useDuration) {
            if (parsedStart == null) return "A duration needs a start time."
            if (parsedStart.hour * 60 + parsedStart.minute + duration.toInt() >= 1440) {
                return "Events cannot extend overnight."
            }
        }
        return null
    }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = ::closeOrConfirm) { Text("Back") }
            Text(if (event == null) "New event" else "Event details", color = Forest)
            TextButton(
                onClick = {
                    error = if (editable) validate() else "Cancelled events cannot be edited."
                    if (error == null) {
                        saving = true
                        scope.launch {
                            try {
                                repository.saveEvent(active, event, draft)
                                onClose()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                error = "Could not save this event. Your draft is still here."
                            } finally {
                                saving = false
                            }
                        }
                    }
                },
                enabled = !saving && editable,
            ) { Text(if (saving) "Saving…" else "Save") }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(title, { title = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                description,
                { description = it },
                label = { Text("Description (optional)") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                OutlinedTextField(date, { date = it }, label = { Text("Date") }, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val current = runCatching { LocalDate.parse(date) }.getOrDefault(selectedDate)
                    DatePickerDialog(
                        context,
                        { _, year, month, day -> date = LocalDate.of(year, month + 1, day).toString() },
                        current.year,
                        current.monthValue - 1,
                        current.dayOfMonth,
                    ).show()
                }) { Text("Choose") }
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                OutlinedTextField(
                    start,
                    { start = it },
                    label = { Text("Start time (optional)") },
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    val current = runCatching { LocalTime.parse(start) }.getOrDefault(LocalTime.NOON)
                    TimePickerDialog(
                        context,
                        { _, hour, minute -> start = "%02d:%02d".format(hour, minute) },
                        current.hour,
                        current.minute,
                        DateFormat.is24HourFormat(context),
                    ).show()
                }) { Text("Choose") }
                TextButton(onClick = { start = ""; end = ""; duration = ""; reminder = false }) {
                    Text("Clear")
                }
            }
            Row {
                TextButton(onClick = { useDuration = false }) { Text(if (!useDuration) "End time" else "Use end time") }
                TextButton(onClick = { useDuration = true }) { Text(if (useDuration) "Duration" else "Use duration") }
            }
            if (useDuration) {
                OutlinedTextField(duration, { duration = it.filter(Char::isDigit) }, label = { Text("Duration (minutes)") })
            } else {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    OutlinedTextField(end, { end = it }, label = { Text("End time (optional)") }, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val current = runCatching { LocalTime.parse(end) }.getOrDefault(LocalTime.NOON)
                        TimePickerDialog(
                            context,
                            { _, hour, minute -> end = "%02d:%02d".format(hour, minute) },
                            current.hour,
                            current.minute,
                            DateFormat.is24HourFormat(context),
                        ).show()
                    }) { Text("Choose") }
                    TextButton(onClick = { end = "" }) { Text("Clear") }
                }
            }
            Row {
                TextButton(onClick = { precision = "exact" }) { Text(if (precision == "exact") "✓ Exact" else "Exact") }
                TextButton(onClick = { precision = "approximate" }) {
                    Text(if (precision == "approximate") "✓ Approximate" else "Approximate")
                }
                TextButton(onClick = { precision = null }) {
                    Text(if (precision == null) "✓ Unspecified" else "Unspecified")
                }
            }
            Row {
                TextButton(onClick = { flexibility = "flexible" }) {
                    Text(if (flexibility == "flexible") "✓ Flexible" else "Flexible")
                }
                TextButton(onClick = { flexibility = "fixed" }) {
                    Text(if (flexibility == "fixed") "✓ Fixed" else "Fixed")
                }
            }
            if (event == null) {
                Text("Classification")
                Row {
                    TextButton(onClick = { classification = "achievable" }) {
                        Text(if (classification == "achievable") "✓ Achievable" else "Achievable")
                    }
                    TextButton(onClick = { classification = "assistance" }) {
                        Text(if (classification == "assistance") "✓ Assistance" else "Assistance")
                    }
                }
            } else if (original.classification == "achievable") {
                Text("Achievement · ${event.achievement ?: "unknown"}")
                Row {
                    TextButton(onClick = {
                        scope.launch {
                            try {
                                repository.correctAchievement(active, event, "completed")
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                error = "Could not update achievement. Try again."
                            }
                        }
                    }) { Text("Completed") }
                    TextButton(onClick = {
                        scope.launch {
                            try {
                                repository.correctAchievement(active, event, "not_completed")
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                error = "Could not update achievement. Try again."
                            }
                        }
                    }) { Text("Not completed") }
                }
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Reminder")
                TextButton(onClick = {
                    reminder = !reminder
                    if (reminder && lead.toIntOrNull() == null) lead = "5"
                }) { Text(if (reminder) "On" else "Off") }
            }
            if (reminder) {
                OutlinedTextField(lead, { lead = it.filter(Char::isDigit) }, label = { Text("Minutes before") })
            }
            TextButton(onClick = { allowOverlap = !allowOverlap }) {
                Text(if (allowOverlap) "✓ Allow intentional overlap" else "Allow intentional overlap")
            }
            if (event?.flexibility == "fixed" && draft.localDate != original.localDate ||
                event?.flexibility == "fixed" &&
                (draft.startTime != original.startTime || draft.endTime != original.endTime ||
                    draft.flexibility != original.flexibility)
            ) {
                TextButton(onClick = { authorizeFixed = !authorizeFixed }) {
                    Text(if (authorizeFixed) "✓ Authorize fixed commitment change" else "Authorize fixed commitment change")
                }
            }
            if (!editable) Text("Cancelled events cannot be edited, but achievement can still be corrected.")
            error?.let { Text(it, color = Error) }
            event?.takeIf { it.lifecycle == "active" }?.let {
                TextButton(onClick = { confirmation = "cancel" }, enabled = !saving) {
                    Text("Cancel event", color = Amber)
                }
                TextButton(onClick = { confirmation = "delete" }, enabled = !saving) {
                    Text("Delete event", color = Error)
                }
            }
        }
        TextButton(onClick = ::closeOrConfirm, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
            Text("Cancel")
        }
    }

    if (confirmation == "discard") {
        UnsavedChangesDialog(
            onKeepEditing = { confirmation = null },
            onDiscard = { confirmation = null; onClose() },
        )
    }
    confirmation?.takeUnless { it == "discard" }?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = {
                Text(
                    when (action) {
                        "delete" -> "Delete event?"
                        else -> "Cancel event?"
                    },
                )
            },
            text = {
                Text(
                    when (action) {
                        "delete" -> "This removes the event and keeps a deletion marker for synchronization."
                        else -> "The event will remain in Daily Events as cancelled."
                    },
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmation = null }) { Text("Keep editing") }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmation = null
                    when (action) {
                        "cancel", "delete" -> event?.let {
                            scope.launch {
                                try {
                                    repository.removeEvent(active, it, action)
                                    onClose()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    error = "Could not save this event change. Your event is still here."
                                }
                            }
                        }
                    }
                }) { Text(action.replaceFirstChar { it.uppercase() }) }
            },
        )
    }
}
