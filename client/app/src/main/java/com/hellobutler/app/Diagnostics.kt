package com.hellobutler.app

import android.util.Log
import okhttp3.Interceptor
import okhttp3.Response
import java.util.UUID
import java.util.concurrent.TimeUnit

internal object Diagnostics {
    const val SESSION_TAG = "HBSession"
    const val NETWORK_TAG = "HBNetwork"
    const val ROOM_TAG = "HBRoom"
    const val WORK_TAG = "HBWork"
    const val INTERACTION_TAG = "HBInteraction"

    fun debug(tag: String, event: String, fields: String = "") {
        if (BuildConfig.DEBUG) Log.d(tag, if (fields.isBlank()) event else "$event $fields")
    }

    fun info(tag: String, event: String, fields: String = "") {
        Log.i(tag, if (fields.isBlank()) event else "$event $fields")
    }

    /** Warnings carry only a safe event, fields and exception type; raw messages are never logged. */
    fun warning(tag: String, event: String, fields: String = "") {
        Log.w(tag, if (fields.isBlank()) event else "$event $fields")
    }

    /** Errors follow the same rule as warnings so release logs cannot expose private payloads. */
    fun error(tag: String, event: String, fields: String = "") {
        Log.e(tag, if (fields.isBlank()) event else "$event $fields")
    }

    fun validateUuid(value: String?): String? =
        value?.let { runCatching { UUID.fromString(it).toString() }.getOrNull() }
}

/**
 * Correlates each request with a fresh X-Request-ID and the business identity in its path.
 * Logs a UUID-free route template and never the raw URL, query, headers or bodies.
 */
internal class RequestCorrelationInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val requestId = UUID.randomUUID().toString()
        val original = chain.request()
        val started = System.nanoTime()
        val (route, interactionId, operationId) = routeOf(original.url.encodedPathSegments)
        val request = original.newBuilder().header("X-Request-ID", requestId).build()
        val fields = "http_request_id=$requestId method=${original.method} route=$route" +
            (interactionId?.let { " interaction_id=$it" } ?: "") +
            (operationId?.let { " operation_id=$it" } ?: "")
        try {
            val response = chain.proceed(request)
            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            val code = response.code
            val detail = "$fields status=$code duration_ms=$elapsed"
            when {
                code >= 500 -> Diagnostics.warning(Diagnostics.NETWORK_TAG, "http_outcome", "$detail outcome=failed reason=server_failure")
                code >= 400 -> Diagnostics.info(Diagnostics.NETWORK_TAG, "http_outcome", "$detail outcome=rejected")
                else -> Diagnostics.debug(Diagnostics.NETWORK_TAG, "http_outcome", "$detail outcome=succeeded")
            }
            return response
        } catch (error: Exception) {
            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            Diagnostics.warning(
                Diagnostics.NETWORK_TAG,
                "transport_outcome",
                "$fields duration_ms=$elapsed exception_type=${error.javaClass.simpleName} " +
                    "phase=dispatch outcome=failed reason=transport",
            )
            throw error
        }
    }

    /** Replace identifiers with a placeholder while keeping validated business IDs for correlation. */
    private fun routeOf(segments: List<String>): Triple<String, String?, String?> {
        var interactionId: String? = null
        var operationId: String? = null
        val template = segments.mapIndexed { index, segment ->
            val uuid = Diagnostics.validateUuid(segment)
            if (uuid == null) segment else {
                when (segments.getOrNull(index - 1)) {
                    "interactions" -> interactionId = uuid
                    "mutations" -> operationId = uuid
                }
                "{id}"
            }
        }.joinToString("/", prefix = "/")
        return Triple(template, interactionId, operationId)
    }
}
