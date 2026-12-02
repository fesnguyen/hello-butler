// Presents the shared Personal Context and Preferences list with offline editing.
package com.hellobutler.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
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
import java.time.LocalTime

private val categories = linkedMapOf(
    "personal_information" to "Personal information",
    "preference" to "Preferences",
    "routine" to "Routines",
    "commitment" to "Commitments",
    "temporary" to "Temporary circumstances",
)
private val weekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** Show cached records and open the same editor from All and Preferences. */
@Composable
internal fun PersonalContextScreen(
    repository: ButlerRepository,
    active: AppState.Active,
    preferences: Boolean,
    onBack: () -> Unit,
    initialEditId: String? = null,
    initialValue: ContextValue? = null,
) {
    val account = active.profile.id
    val flow = remember(account) { repository.context(account) }
    val updates by flow.collectAsState(initial = null)
    val rows = updates.orEmpty()
    val refreshErrors by repository.contextErrors.collectAsState()
    val connected by repository.onlineState.collectAsState()
    val scope = rememberCoroutineScope()
    var filter by rememberSaveable { mutableStateOf(preferences) }
    var editing by remember { mutableStateOf<LocalContext?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var conflict by remember { mutableStateOf<LocalContext?>(null) }
    LaunchedEffect(initialEditId, rows) {
        if (initialEditId != null && editing == null) {
            editing = rows.firstOrNull { it.id == initialEditId }
        }
    }
    LaunchedEffect(initialValue) {
        if (initialValue != null) adding = true
    }
    if (editing != null || adding) {
        ContextEditor(repository, active, editing, filter, initialValue) {
            editing = null
            adding = false
        }
        return
    }

    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // The navigation and filter stay fixed while the cached groups scroll.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBack) { Text("Back") }
            TextButton(onClick = { adding = true }) { Text("Add") }
        }
        Text(if (filter) "Preferences" else "Personal Context", color = Forest)
        Row {
            TextButton(onClick = { filter = false }, enabled = filter) { Text("All") }
            TextButton(onClick = { filter = true }, enabled = !filter) { Text("Preferences") }
            TextButton(onClick = { repository.schedule(account) }) { Text("Refresh") }
        }
        if (!connected || active.offline) Text("Offline · Showing saved records", color = Amber)
        else refreshErrors[account]?.let { Text(it, color = Error) }
        if (updates == null) Text("Loading saved records…")
        val visible = rows.mapNotNull { row ->
            val proposal = row.proposal()
            val value = if (proposal?.action == "remove" && row.problem == null) null
            else proposal?.value ?: row.acceptedValue()
            value?.let { row to it }
        }.filter { !filter || it.second.category == "preference" }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (updates != null && visible.isEmpty() && rows.none { it.problem != null }) {
                item { TextButton(onClick = { adding = true }) { Text("Add your first record") } }
            }
            for ((category, label) in categories) {
                val group = visible.filter { it.second.category == category }
                if (group.isNotEmpty()) item(key = category) { Text(label, color = Forest) }
                items(group, key = { it.first.id }) { (row, value) ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(value.content)
                        val details = listOfNotNull(
                            listOfNotNull(value.startDate, value.endDate).distinct().joinToString(" – ")
                                .ifBlank { null },
                            value.localTime,
                            value.weekdays?.joinToString { weekdays[it] },
                        )
                        if (details.isNotEmpty()) Text(details.joinToString(" · "), color = Forest)
                        if (value.suppressed) Text("Occurrence skipped", color = Amber)
                        when {
                            row.problem != null -> TextButton(onClick = { conflict = row }) { Text("Resolve conflict") }
                            else -> {
                                if (row.operation != null) Text("Pending sync", color = Amber)
                                TextButton(onClick = { editing = row }) { Text("Edit") }
                            }
                        }
                    }
                }
            }
            val hiddenConflicts = rows.filter { row ->
                row.problem != null && visible.none { it.first.id == row.id } &&
                    (!filter || row.proposal()?.value?.category == "preference" ||
                        row.acceptedValue()?.category == "preference")
            }
            items(hiddenConflicts, key = { it.id }) { row ->
                TextButton(onClick = { conflict = row }) { Text("Review unresolved context change") }
            }
        }
    }
    conflict?.let { row ->
        AlertDialog(
            onDismissRequest = { conflict = null },
            title = { Text("Review context change") },
            text = {
                Column {
                    Text(row.problem.orEmpty())
                    Text("Accepted · " + (row.acceptedValue()?.content ?: "No saved record"))
                    Text("Your change · " + (row.proposal()?.value?.content ?: "Delete this record"))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    scope.launch {
                        repository.keepAccepted(active, row)
                        conflict = null
                    }
                }) { Text("Keep accepted") }
            },
            confirmButton = {
                TextButton(onClick = { conflict = null; editing = row }) { Text("Review edit") }
            },
        )
    }
}

/** Edit a draft against the displayed revision and require confirmation before discarding it. */
@Composable
private fun ContextEditor(
    repository: ButlerRepository,
    active: AppState.Active,
    row: LocalContext?,
    preference: Boolean,
    initialValue: ContextValue?,
    onClose: () -> Unit,
) {
    val original = row?.proposal()?.value ?: row?.acceptedValue() ?: initialValue ?: ContextValue(
        if (preference) "preference" else "personal_information", "",
    )
    val scope = rememberCoroutineScope()
    var category by rememberSaveable { mutableStateOf(original.category) }
    var content by rememberSaveable { mutableStateOf(original.content) }
    var start by rememberSaveable { mutableStateOf(original.startDate.orEmpty()) }
    var end by rememberSaveable { mutableStateOf(original.endDate.orEmpty()) }
    var time by rememberSaveable { mutableStateOf(original.localTime.orEmpty()) }
    var days by rememberSaveable {
        mutableStateOf((original.weekdays.orEmpty()).fold(0) { mask, day -> mask or (1 shl day) })
    }
    var suppressed by rememberSaveable { mutableStateOf(original.suppressed) }
    var bounded by rememberSaveable { mutableStateOf(start.isNotEmpty() || end.isNotEmpty()) }
    var confirmation by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val showDates = bounded || category in setOf("temporary", "commitment") || original.exceptionTo != null
    val showSchedule = category in setOf("routine", "commitment") || original.localTime != null
    val draft = ContextValue(
        category, content,
        start.trim().takeIf { showDates && it.isNotEmpty() },
        end.trim().takeIf { showDates && it.isNotEmpty() },
        time.trim().takeIf { showSchedule && it.isNotEmpty() },
        weekdays.indices.filter { days and (1 shl it) != 0 }
            .takeIf { showSchedule && it.isNotEmpty() },
        original.exceptionTo,
        suppressed,
    )

    // Use one discard check for the system and app bar Back actions.
    val back = {
        if (!saving) {
            if (draft == original) onClose() else confirmation = "discard"
        }
    }
    BackHandler(onBack = back)
    fun save(value: ContextValue?) {
        error = value?.let(::validateContext)
        if (error != null) return
        saving = true
        scope.launch {
            try {
                repository.saveContext(active, row, value?.copy(content = value.content.trim()))
                onClose()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Could not save the edit. Try again."
            } finally {
                saving = false
            }
        }
    }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = back) { Text("Back") }
            TextButton(onClick = { save(draft) }, enabled = !saving) { Text("Save") }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(if (row == null) "Add context" else "Edit context", color = Forest)
            for ((key, label) in categories) {
                TextButton(onClick = { category = key }, enabled = category != key && original.exceptionTo == null) {
                    Text(label)
                }
            }
            OutlinedTextField(content, { content = it }, label = { Text("In your own words") },
                minLines = 3, modifier = Modifier.fillMaxWidth())
            if (category !in setOf("temporary", "commitment") && original.exceptionTo == null) {
                TextButton(onClick = { bounded = !bounded }) {
                    Text(if (bounded) "Use no date limits" else "Limit to specific dates")
                }
            }
            if (showDates) {
                OutlinedTextField(start, { start = it }, label = { Text("Start date (YYYY-MM-DD)") })
                OutlinedTextField(end, { end = it }, label = { Text("End date (YYYY-MM-DD)") })
            }
            if (original.exceptionTo != null) {
                TextButton(onClick = { suppressed = !suppressed }) {
                    Text(if (suppressed) "Restore this occurrence" else "Skip this occurrence")
                }
            }
            if (showSchedule) {
                OutlinedTextField(time, { time = it }, label = { Text("Local time (HH:MM)") })
                if (original.exceptionTo == null) {
                    weekdays.chunked(4).forEachIndexed { group, names ->
                        Row {
                            names.forEachIndexed { index, name ->
                                val mask = 1 shl (group * 4 + index)
                                TextButton(onClick = { days = days xor mask }) {
                                    Text(if (days and mask != 0) "✓ $name" else name)
                                }
                            }
                        }
                    }
                }
            }
            error?.let { Text(it, color = Error) }
            if (row != null) TextButton(onClick = { confirmation = "delete" }, enabled = !saving) {
                Text("Delete", color = Error)
            }
            TextButton(onClick = back) { Text("Cancel") }
        }
    }
    confirmation?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(if (action == "delete") "Delete this record?" else "Discard your draft?") },
            text = if (action == "delete") ({ Text(original.content) }) else null,
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Keep editing") } },
            confirmButton = {
                Button(onClick = { confirmation = null; if (action == "delete") save(null) else onClose() }) {
                    Text(if (action == "delete") "Delete" else "Discard")
                }
            },
        )
    }
}

/** Reject incoherent applicability before the editor writes its offline operation. */
private fun validateContext(value: ContextValue): String? {
    if (value.content.trim().length !in 1..10000) return "Enter 1–10,000 characters."
    val start = value.startDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val end = value.endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    if ((value.startDate != null && start == null) || (value.endDate != null && end == null)) {
        return "Use valid dates in YYYY-MM-DD format."
    }
    if (start != null && end != null && end < start) return "End date must be on or after the start."
    if (value.category == "temporary" && (start == null || end == null)) return "Enter both dates."
    if (value.exceptionTo != null && (start == null || end != start)) return "Use one date for the exception."
    if (value.localTime != null && runCatching { LocalTime.parse(value.localTime) }.isFailure) {
        return "Enter a valid local time."
    }
    return null
}
