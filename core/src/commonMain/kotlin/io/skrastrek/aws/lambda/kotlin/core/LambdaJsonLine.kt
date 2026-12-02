package io.skrastrek.aws.lambda.kotlin.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

/** A logged exception as a [lambdaJsonLine] carries it. */
class LoggedError(
    val type: String,
    val message: String?,
    val stackTrace: String,
)

/**
 * One log event as one line of JSON in the shape Lambda's JSON log format reads: Lambda's log-level filtering
 * applies only to a line with a `level` key and an RFC 3339 `timestamp`, and a line that is already JSON is not
 * encoded again.
 *
 * [context] becomes top-level keys. A key that collides with the envelope is dropped rather than allowed to
 * replace it, since `level` and `timestamp` are what the filter reads. [error] keeps its stack trace as one JSON
 * string, so a trace stays one log event.
 *
 * Public so an application's JVM log encoder can write the same line the Native runtime does.
 */
fun lambdaJsonLine(
    epochMillis: Long,
    level: String,
    message: String?,
    logger: String,
    context: Map<String, String?>,
    thread: String? = null,
    error: LoggedError? = null,
): JsonObject =
    buildJsonObject {
        put(TIMESTAMP, Instant.fromEpochMilliseconds(epochMillis).toString())
        put(LEVEL, level)
        put(MESSAGE, message)
        put(LOGGER, logger)
        for ((key, value) in context) if (value != null && key !in RESERVED_KEYS) put(key, value)
        thread?.let { put(THREAD, it) }
        error?.let {
            put(
                ERROR,
                buildJsonObject {
                    put("type", it.type)
                    it.message?.let { message -> put("message", message) }
                    put("stack_trace", it.stackTrace)
                },
            )
        }
    }

private const val TIMESTAMP = "timestamp"
private const val LEVEL = "level"
private const val MESSAGE = "message"
private const val LOGGER = "logger"
private const val THREAD = "thread"
private const val ERROR = "error"

private val RESERVED_KEYS = setOf(TIMESTAMP, LEVEL, MESSAGE, LOGGER, THREAD, ERROR)
