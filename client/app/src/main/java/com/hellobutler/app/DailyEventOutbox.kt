// Builds immutable event operations and projects accepted wire records into the local timeline.
package com.hellobutler.app

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/** Fields directly edited by the user; IDs and revisions remain server-owned. */
@Serializable
internal data class DailyEventDraft(
    val title: String,
    val description: String? = null,
    @SerialName("local_date") val localDate: String,
    @SerialName("start_time") val startTime: String? = null,
    @SerialName("end_time") val endTime: String? = null,
    val precision: String? = "exact",
    val flexibility: String = "flexible",
    val classification: String = "achievable",
    @SerialName("reminder_enabled") val reminderEnabled: Boolean = false,
    @SerialName("reminder_lead_minutes") val reminderLeadMinutes: Int? = null,
    val achievement: String? = "unknown",
    val allowOverlap: Boolean = false,
    val authorizeFixedChange: Boolean = false,
)

internal fun LocalDailyEvent.draft(): DailyEventDraft =
    DailyEventDraft(
        title = title.orEmpty(),
        description = description,
        localDate = localDate,
        startTime = startTime,
        endTime = endTime,
        precision = precision,
        flexibility = flexibility ?: "flexible",
        classification = classification ?: "achievable",
        reminderEnabled = reminderLeadMinutes != null,
        reminderLeadMinutes = reminderLeadMinutes,
        achievement = achievement,
        allowOverlap = overlapAuthorized,
        authorizeFixedChange = authorizeFixedChange,
    )

internal fun DailyEventDraft.local(
    account: String,
    localId: String,
    serverId: String? = null,
    revision: Int = 0,
    lifecycle: String = "active",
    updatedAt: Long = System.currentTimeMillis(),
    accepted: String? = null,
): LocalDailyEvent = LocalDailyEvent(
    account = account,
    localId = localId,
    serverId = serverId,
    revision = revision,
    lifecycle = lifecycle,
    title = title,
    description = description,
    localDate = localDate,
    startTime = startTime,
    endTime = endTime,
    precision = precision,
    flexibility = flexibility,
    classification = classification,
    achievement = achievement,
    reminderLeadMinutes = reminderLeadMinutes,
    overlapAuthorized = allowOverlap,
    authorizeFixedChange = authorizeFixedChange,
    updatedAt = updatedAt,
    accepted = accepted,
)

internal fun DailyEventRecord.local(
    account: String,
    localId: String = id,
    accepted: String = backendJson.encodeToString(DailyEventRecord.serializer(), this),
): LocalDailyEvent = LocalDailyEvent(
    account = account,
    localId = localId,
    serverId = id,
    revision = revision,
    lifecycle = lifecycle,
    title = title,
    description = description,
    localDate = localDate,
    startTime = startTime,
    endTime = endTime,
    precision = precision,
    flexibility = flexibility,
    classification = classification,
    achievement = achievement,
    reminderLeadMinutes = reminderLeadMinutes,
    sourceContextId = sourceContextId,
    sourceOccurrenceKey = sourceOccurrenceKey,
    overlapAuthorized = overlapAuthorized,
    updatedAt = Instant.parse(updatedAt).toEpochMilli(),
    accepted = accepted,
)

internal fun createEventPayload(draft: DailyEventDraft): JsonObject = buildJsonObject {
    put("operation", "create")
    put("title", draft.title)
    draft.description?.let { put("description", it) } ?: put("description", JsonNull)
    put("local_date", draft.localDate)
    draft.startTime?.let { put("start_time", it) } ?: put("start_time", JsonNull)
    draft.endTime?.let { put("end_time", it) } ?: put("end_time", JsonNull)
    if (draft.startTime == null) put("precision", "unspecified")
    else draft.precision?.let { put("precision", it) } ?: put("precision", JsonNull)
    put("flexibility", draft.flexibility)
    put("classification", draft.classification)
    put("reminder_enabled", draft.reminderEnabled)
    put("allow_overlap", draft.allowOverlap)
    draft.reminderLeadMinutes?.let { put("reminder_lead_minutes", it) }
}

internal fun updateEventPayload(
    row: LocalDailyEvent,
    base: DailyEventRecord,
): JsonObject {
    val draft = row.draft()
    val changes = buildJsonObject {
        if (draft.title != base.title) put("title", draft.title)
        if (draft.description != base.description) {
            put("description", draft.description?.let(::JsonPrimitive) ?: JsonNull)
        }
        if (draft.localDate != base.localDate) put("local_date", draft.localDate)
        if (draft.startTime != base.startTime) {
            put("start_time", draft.startTime?.let(::JsonPrimitive) ?: JsonNull)
        }
        if (draft.endTime != base.endTime) {
            put("end_time", draft.endTime?.let(::JsonPrimitive) ?: JsonNull)
        }
        if (draft.precision != base.precision) {
            put("precision", draft.precision?.let(::JsonPrimitive) ?: JsonNull)
        }
        if (draft.flexibility != base.flexibility) put("flexibility", draft.flexibility)
        if (draft.allowOverlap != base.overlapAuthorized) put("allow_overlap", draft.allowOverlap)
        if (draft.reminderEnabled != (base.reminderLeadMinutes != null)) {
            put("reminder_enabled", draft.reminderEnabled)
        }
        if (draft.reminderEnabled && draft.reminderLeadMinutes != base.reminderLeadMinutes) {
            draft.reminderLeadMinutes?.let { put("reminder_lead_minutes", it) }
                ?: put("reminder_lead_minutes", JsonNull)
        }
    }
    return buildJsonObject {
        put("operation", "update")
        put("event_id", row.serverId ?: base.id)
        put("expected_revision", row.revision)
        if (draft.authorizeFixedChange) put("authorize_fixed_change", true)
        put("changes", changes)
    }
}

internal fun removalEventPayload(row: LocalDailyEvent, action: String): JsonObject = buildJsonObject {
    put("operation", action)
    put("event_id", row.serverId ?: row.localId)
    put("expected_revision", row.revision)
}

internal fun achievementEventPayload(row: LocalDailyEvent, achievement: String): JsonObject =
    buildJsonObject {
        put("operation", "correct_achievement")
        put("event_id", row.serverId ?: row.localId)
        put("expected_revision", row.revision)
        put("achievement", achievement)
    }
