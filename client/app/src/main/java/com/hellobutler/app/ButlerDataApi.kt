// Describes the wire contracts for shared Personal Context and Natural Interaction.
package com.hellobutler.app

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.MultipartBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query

/** Editable user-perspective information and local applicability. */
@Serializable
internal data class ContextValue(
    val category: String,
    val content: String,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("local_time") val localTime: String? = null,
    val weekdays: List<Int>? = null,
    @SerialName("exception_to") val exceptionTo: String? = null,
    val suppressed: Boolean = false,
)

/** Carries the accepted revision, including deletion markers for synchronization. */
@Serializable
internal data class ContextRecord(
    val id: String,
    val revision: Int,
    val deleted: Boolean,
    val value: ContextValue? = null,
)

/** Sends a stable change against the revision the user reviewed. */
@Serializable
internal data class ContextChange(
    val action: String,
    @SerialName("record_id") val recordId: String? = null,
    @SerialName("expected_revision") val expectedRevision: Int? = null,
    val value: ContextValue? = null,
)

/** Supplies the accepted value, or the reason a local edit requires attention. */
@Serializable
internal data class ContextReceipt(
    val outcome: String,
    @SerialName("operation_id") val operationId: String? = null,
    val record: ContextRecord? = null,
    val reason: String? = null,
)

/** Carries canonical server text for both Text and Talk. */
@Serializable
internal data class ButlerMessage(
    val id: String,
    @SerialName("request_id") val requestId: String,
    val author: String,
    val text: String,
    @SerialName("created_at") val createdAt: String,
)

/** Reconciles a submitted request with its actual attempt and conversation entries. */
@Serializable
internal data class InteractionReceipt(
    val id: String,
    val status: String,
    val attempt: Int,
    val messages: List<ButlerMessage>,
    val error: String? = null,
)

/** Accepted authoritative event row or tombstone. */
@Serializable
internal data class DailyEventRecord(
    val id: String,
    val revision: Int,
    val lifecycle: String,
    val title: String? = null,
    val description: String? = null,
    @SerialName("local_date") val localDate: String,
    @SerialName("start_time") val startTime: String? = null,
    @SerialName("end_time") val endTime: String? = null,
    val precision: String? = null,
    val flexibility: String? = null,
    val classification: String? = null,
    val achievement: String? = null,
    @SerialName("reminder_lead_minutes") val reminderLeadMinutes: Int? = null,
    @SerialName("source_context_id") val sourceContextId: String? = null,
    @SerialName("source_occurrence_key") val sourceOccurrenceKey: String? = null,
    @SerialName("overlap_authorized") val overlapAuthorized: Boolean = false,
    @SerialName("updated_at") val updatedAt: String,
)

/** Reconciles one direct event operation using its durable operation identity. */
@Serializable
internal data class DailyEventReceipt(
    @SerialName("operation_id") val operationId: String? = null,
    val outcome: String,
    val event: DailyEventRecord? = null,
    val reason: String? = null,
)

/** A backend-derived upcoming occurrence that links back to its source context. */
@Serializable
internal data class UpcomingOccurrence(
    val record: ContextRecord,
    @SerialName("occurrence_date") val occurrenceDate: String,
)

/** Connects account-scoped synchronization to the existing authenticated transport. */
internal interface ButlerDataApi {
    /** Refresh the accepted context snapshot and tombstones. */
    @GET("account/context")
    suspend fun context(@Header("Authorization") auth: String): List<ContextRecord>

    /** Retrieve a complete accepted event snapshot, including tombstones, for reconciliation. */
    @GET("account/events/snapshot")
    suspend fun eventSnapshot(@Header("Authorization") auth: String): List<DailyEventRecord>

    /** Retrieve one date for refresh diagnostics and explicit server validation. */
    @GET("account/events")
    suspend fun events(
        @Header("Authorization") auth: String,
        @Query("day") day: String,
    ): List<DailyEventRecord>

    /** Retrieve derived routine and commitment occurrences for a local-date range. */
    @GET("account/context/upcoming")
    suspend fun upcoming(
        @Header("Authorization") auth: String,
        @Query("day") day: String,
        @Query("through") through: String,
    ): List<UpcomingOccurrence>

    /** Submit or replay one immutable event mutation. */
    @PUT("account/events/mutations/{id}")
    suspend fun mutateEvent(
        @Header("Authorization") auth: String,
        @Path("id") id: String,
        @Body operation: JsonObject,
    ): DailyEventReceipt

    /** Send or replay an immutable edit against its original revision. */
    @PUT("account/context/mutations/{id}")
    suspend fun change(
        @Header("Authorization") auth: String, @Path("id") id: String, @Body change: ContextChange,
    ): ContextReceipt

    /** Cache the latest history or page from an older entry. */
    @GET("account/conversation")
    suspend fun conversation(
        @Header("Authorization") auth: String, @Query("before") before: String? = null,
    ): List<ButlerMessage>

    /** Recover an accepted request or read its outcome. */
    @GET("account/interactions/{id}")
    suspend fun interaction(@Header("Authorization") auth: String, @Path("id") id: String): InteractionReceipt

    /** Upload one original Text or Talk interaction. */
    @Multipart
    @PUT("account/interactions/{id}")
    suspend fun submit(
        @Header("Authorization") auth: String, @Path("id") id: String, @Part parts: List<MultipartBody.Part>,
    ): InteractionReceipt

    /** Retry a definitive failure against its completed attempt. */
    @Multipart
    @POST("account/interactions/{id}/retry")
    suspend fun retry(
        @Header("Authorization") auth: String, @Path("id") id: String, @Part parts: List<MultipartBody.Part>,
    ): InteractionReceipt

    /** Stop pending work or reconcile an already committed outcome. */
    @POST("account/interactions/{id}/cancel")
    suspend fun cancel(@Header("Authorization") auth: String, @Path("id") id: String): InteractionReceipt
}
