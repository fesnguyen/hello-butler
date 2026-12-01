// Describes the wire contracts for shared Personal Context and Natural Interaction.
package com.hellobutler.app

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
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

/** Connects account-scoped synchronization to the existing authenticated transport. */
internal interface ButlerDataApi {
    /** Refresh the accepted context snapshot and tombstones. */
    @GET("account/context")
    suspend fun context(@Header("Authorization") auth: String): List<ContextRecord>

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
