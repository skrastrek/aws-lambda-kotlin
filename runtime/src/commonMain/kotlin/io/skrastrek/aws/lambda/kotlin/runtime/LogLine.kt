package io.skrastrek.aws.lambda.kotlin.runtime

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.time.Clock

/**
 * One log line as a JSON object. Lambda's JSON log format reads `level` and `timestamp` from it, so the
 * function's application log level applies, and a multi-line message or stack trace stays one log event.
 */
internal fun logLine(
    level: String,
    message: String,
    requestId: String,
    error: Exception? = null,
): String =
    buildJsonObject {
        put("timestamp", Clock.System.now().toString())
        put("level", level)
        put("message", message)
        put("requestId", requestId)
        error?.let { putError(it) }
    }.toString()

/** [e] in the shape the Runtime API takes a function error in. */
internal fun JsonObjectBuilder.putError(e: Exception) {
    put("errorType", e::class.qualifiedName ?: "Unknown")
    put("errorMessage", e.message ?: "Unknown error")
    putJsonArray("stackTrace") { e.stackTraceToString().lines().filter { it.isNotBlank() }.forEach { add(it.trim()) } }
}
