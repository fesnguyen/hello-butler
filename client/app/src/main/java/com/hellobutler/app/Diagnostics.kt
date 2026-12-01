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
    const val CONTEXT_TAG = "HBContext"

    fun debug(tag: String, event: String, fields: String = "") {
        if (BuildConfig.DEBUG) Log.d(tag, if (fields.isBlank()) event else "$event $fields")
    }

    fun info(tag: String, event: String, fields: String = "") {
        Log.i(tag, if (fields.isBlank()) event else "$event $fields")
    }

    fun warning(tag: String, event: String, fields: String = "", throwable: Throwable? = null) {
        Log.w(tag, if (fields.isBlank()) event else "$event $fields", throwable)
    }

    fun error(tag: String, event: String, fields: String = "", throwable: Throwable? = null) {
        Log.e(tag, if (fields.isBlank()) event else "$event $fields", throwable)
    }

    fun validateUuid(value: String?): String? =
        value?.let { runCatching { UUID.fromString(it).toString() }.getOrNull() }
}

internal class RequestCorrelationInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val requestId = UUID.randomUUID().toString()
        val started = System.nanoTime()
        val request = chain.request().newBuilder()
            .header("X-Request-ID", requestId)
            .build()
        var status = 0
        try {
            val response = chain.proceed(request)
            status = response.code
            return response
        } catch (error: Throwable) {
            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            Diagnostics.warning(
                Diagnostics.NETWORK_TAG,
                "transport_outcome",
                "request_id=$requestId phase=dispatch status=none " +
                    "duration_ms=$elapsed exception_type=${error.javaClass.simpleName} outcome=failed",
            )
            throw error
        } finally {
            if (status != 0) {
                val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                Diagnostics.debug(
                    Diagnostics.NETWORK_TAG,
                    "http_outcome",
                    "request_id=$requestId status=$status duration_ms=$elapsed " +
                        "outcome=${if (status < 400) "succeeded" else "rejected"}",
                )
            }
        }
    }
}
