// Transitions durable Personal Context operations between local editing, submission and reconciliation.
package com.hellobutler.app

/** Show the last accepted value independently of pending or conflicted edits. */
internal fun LocalContext.acceptedValue(): ContextValue? =
    accepted?.let { backendJson.decodeFromString(ContextValue.serializer(), it) }

/** Read the exact payload tied to the current operation identity. */
internal fun LocalContext.outgoingChange(): ContextChange? =
    change?.let { backendJson.decodeFromString(ContextChange.serializer(), it) }

/** Show the most recent intent even while an older operation is being replayed. */
internal fun LocalContext.proposal(): ContextChange? =
    followUp?.let { backendJson.decodeFromString(ContextChange.serializer(), it) } ?: outgoingChange()

/** Merge server data without rolling back a newer cached revision or clearing local intent. */
internal fun LocalContext.withAccepted(record: ContextRecord): LocalContext =
    if (record.revision < revision) this else copy(
        revision = record.revision,
        accepted = record.value?.let { backendJson.encodeToString(ContextValue.serializer(), it) },
    )

/** Save the latest edit against the current base, or queue it behind an unresolved submission. */
internal fun LocalContext.stage(value: ContextValue?, operationId: String): LocalContext? {
    if (submitted && problem == null) {
        val intent = if (value == null) ContextChange("remove") else ContextChange("update", value = value)
        return copy(followUp = backendJson.encodeToString(ContextChange.serializer(), intent))
    }
    if (value == null && accepted == null) return if (revision == 0) null else clearEdit()
    return queue(value, id, revision, operationId)
}

/** Drop a completed operation or an explicitly discarded edit from the local queue. */
internal fun LocalContext.clearEdit(): LocalContext =
    copy(operation = null, change = null, problem = null, submitted = false, followUp = null)

/** Apply one receipt while retaining the latest intention for retry or conflict review. */
internal fun LocalContext.reconcile(
    receipt: ContextReceipt,
    cached: LocalContext,
    nextId: () -> String,
): LocalContext {
    val record = receipt.record
    val merged = if (record != null) cached.withAccepted(record) else cached
    val reviewed = merged.clearEdit()
    if (receipt.outcome != "accepted" || record == null) {
        return reviewed.copy(
            operation = operation,
            change = change,
            followUp = followUp,
            problem = receipt.reason ?: "Review this edit",
        )
    }
    if (followUp == null) return reviewed

    // Use the receipt's revision, even if a more recent snapshot is already cached.
    // The backend will surface a conflict rather than silently overwrite that newer version.
    return reviewed.queue(proposal()?.value, record.id, record.revision, nextId())
}

/** Create the one payload a worker may submit, using the server identity and base revision. */
private fun LocalContext.queue(
    value: ContextValue?,
    recordId: String,
    baseRevision: Int,
    operationId: String,
): LocalContext {
    val payload = when {
        value == null -> ContextChange("remove", recordId, baseRevision)
        baseRevision == 0 || (accepted == null && problem != null) -> ContextChange("add", value = value)
        else -> ContextChange("update", recordId, baseRevision, value)
    }
    return clearEdit().copy(
        operation = operationId,
        change = backendJson.encodeToString(ContextChange.serializer(), payload),
    )
}
