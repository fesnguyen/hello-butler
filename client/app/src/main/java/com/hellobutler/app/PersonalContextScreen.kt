// Presents one Personal Context collection and its offline editor.
package com.hellobutler.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val weekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** Show cached records and open the same editor for learned and manually entered information. */
@Composable
internal fun PersonalContextScreen(
    repository: ButlerRepository,
    active: AppState.Active,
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
    var editId by rememberSaveable { mutableStateOf(initialEditId) }
    var editingJson by rememberSaveable(editId) { mutableStateOf<String?>(null) }
    val editing = remember(editingJson) {
        editingJson?.let { backendJson.decodeFromString(LocalContext.serializer(), it) }
    }
    // Keep the revision from when editing opened, even if synchronization publishes a new row.
    LaunchedEffect(editId, rows) {
        if (editingJson == null) {
            rows.firstOrNull { it.id == editId }?.let {
                editingJson = backendJson.encodeToString(LocalContext.serializer(), it)
            }
        }
    }
    var adding by rememberSaveable { mutableStateOf(false) }
    var conflict by remember { mutableStateOf<LocalContext?>(null) }
    if (editing != null || adding || (initialValue != null && initialEditId == null)) {
        val directEntry = initialEditId != null || initialValue != null
        ContextEditor(repository, active, editing, initialValue) {
            if (directEntry) onBack() else {
                editId = null
                adding = false
            }
        }
        return
    }

    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        ButlerPageHeading("Personal Context", onBack)
        if (!connected || active.offline) Text("Offline · Showing saved records", color = Amber)
        else refreshErrors[account]?.let {
            Text(it, color = Error)
            TextButton(onClick = { repository.schedule(account) }) { Text("Retry") }
        }
        if (updates == null) Text("Loading saved records…")
        val visible = rows.mapNotNull { row ->
            val proposal = row.proposal()
            val value = if (proposal?.action == "remove" && row.problem == null) null
            else proposal?.value ?: row.acceptedValue()
            value?.let { row to it }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (updates != null && visible.isEmpty() && rows.none { it.problem != null }) {
                item { Text("No context saved yet.") }
            }
            items(visible, key = { it.first.id }) { (row, value) ->
                MaterialSurface(
                    color = Surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, SubtleBorder),
                ) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Text(value.content, style = MaterialTheme.typography.bodyLarge)
                            val details = listOfNotNull(
                                listOfNotNull(value.startDate, value.endDate).distinct().joinToString(" – ")
                                    .ifBlank { null },
                                value.localTime,
                                value.weekdays?.joinToString { weekdays[it] },
                            )
                            if (details.isNotEmpty()) Text(details.joinToString(" · "), color = Forest)
                            if (value.suppressed) Text("Occurrence skipped", color = Amber)
                            if (row.problem != null) Text("Review sync", color = Error)
                            else if (row.operation != null) Text("Pending sync", color = Forest)
                        }
                        IconButton(onClick = {
                            if (row.problem != null) conflict = row else editId = row.id
                        }) {
                            Icon(Icons.Filled.MoreVert, "Configure context", tint = Ink)
                        }
                    }
                }
            }
            val hiddenConflicts = rows.filter { row ->
                row.problem != null && visible.none { it.first.id == row.id }
            }
            items(hiddenConflicts, key = { it.id }) { row ->
                TextButton(onClick = { conflict = row }) { Text("Review unresolved context change") }
            }
        }
        Button(
            onClick = { adding = true },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp).heightIn(min = 48.dp),
        ) {
            Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
            Text("Add Context", Modifier.padding(start = 6.dp))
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
                TextButton(onClick = { conflict = null; editId = row.id }) { Text("Review edit") }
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
    initialValue: ContextValue?,
    onClose: () -> Unit,
) {
    val original = row?.proposal()?.value ?: row?.acceptedValue()
        ?: initialValue?.copy(suppressed = false) ?: ContextValue("personal_information", "")
    val initial = initialValue ?: original
    val scope = rememberCoroutineScope()
    val category = initial.category
    var content by rememberSaveable { mutableStateOf(initial.content) }
    var start by rememberSaveable { mutableStateOf(initial.startDate.orEmpty()) }
    var end by rememberSaveable { mutableStateOf(initial.endDate.orEmpty()) }
    var time by rememberSaveable { mutableStateOf(initial.localTime.orEmpty()) }
    var days by rememberSaveable {
        mutableStateOf((initial.weekdays.orEmpty()).fold(0) { mask, day -> mask or (1 shl day) })
    }
    var suppressed by rememberSaveable { mutableStateOf(initial.suppressed) }
    var confirmation by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val showDates = start.isNotEmpty() || end.isNotEmpty() ||
        initial.startDate != null || initial.endDate != null ||
        category in setOf("temporary", "commitment") || initial.exceptionTo != null
    val showSchedule = category in setOf("routine", "commitment") ||
        initial.localTime != null || !initial.weekdays.isNullOrEmpty()
    val draft = ContextValue(
        category, content,
        start.trim().takeIf { showDates && it.isNotEmpty() },
        end.trim().takeIf { showDates && it.isNotEmpty() },
        time.trim().takeIf { showSchedule && it.isNotEmpty() },
        weekdays.indices.filter { days and (1 shl it) != 0 }
            .takeIf { showSchedule && it.isNotEmpty() },
        initial.exceptionTo,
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

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 20.dp)) {
        ButlerPageHeading(if (row == null) "Add Context" else "Edit Context", back, enabled = !saving)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ButlerFieldLabel("Context")
            OutlinedTextField(
                content, { content = it }, enabled = !saving, minLines = 7,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Context" },
                shape = RoundedCornerShape(9.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = Surface,
                    focusedContainerColor = Surface,
                    unfocusedBorderColor = Outline,
                ),
            )
            if (showDates) {
                OutlinedTextField(start, { start = it }, label = { Text("Start date (YYYY-MM-DD)") })
                OutlinedTextField(end, { end = it }, label = { Text("End date (YYYY-MM-DD)") })
            }
            if (initial.exceptionTo != null) {
                TextButton(onClick = { suppressed = !suppressed }) {
                    Text(if (suppressed) "Restore this occurrence" else "Skip this occurrence")
                }
            }
            if (showSchedule) {
                OutlinedTextField(time, { time = it }, label = { Text("Local time (HH:MM)") })
                if (initial.exceptionTo == null) {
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
        }
        Column(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { save(draft) },
                enabled = !saving && draft != original,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(
                    disabledContainerColor = Forest.copy(alpha = 0.72f),
                    disabledContentColor = Color.White,
                ),
            ) { Text("Save") }
            OutlinedButton(
                onClick = back,
                enabled = !saving,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                border = BorderStroke(1.dp, Outline),
            ) { Text("Cancel") }
            if (row != null) {
                TextButton(
                    onClick = { confirmation = "delete" },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Delete", color = Error) }
            }
        }
    }
    if (confirmation == "discard") {
        UnsavedChangesDialog(
            onKeepEditing = { confirmation = null },
            onDiscard = { confirmation = null; onClose() },
        )
    }
    if (confirmation == "delete") {
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text("Delete this record?") },
            text = { Text(original.content) },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Cancel") } },
            confirmButton = {
                Button(onClick = { confirmation = null; save(null) }) {
                    Text("Delete")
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
