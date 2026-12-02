package io.skrastrek.aws.lambda.kotlin.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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
        put(TIMESTAMP, rfc3339Millis(epochMillis))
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

/** RFC 3339 in UTC, always to milliseconds: a fixed width, where an ISO instant omits a zero fraction. */
fun rfc3339Millis(epochMillis: Long): String {
    val days = epochMillis.floorDiv(MILLIS_PER_DAY)
    val ofDay = epochMillis.mod(MILLIS_PER_DAY)
    // Civil date from days since 1970-01-01, after Howard Hinnant's `civil_from_days`: the library carries no
    // date-time dependency for one formatter.
    val z = days + 719_468
    val era = z.floorDiv(146_097)
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = yoe + era * 400 + if (month <= 2) 1 else 0

    fun Long.pad(width: Int) = toString().padStart(width, '0')
    return "${year.pad(4)}-${month.pad(2)}-${day.pad(2)}T" +
        "${(ofDay / 3_600_000).pad(2)}:${(ofDay / 60_000 % 60).pad(2)}:${(ofDay / 1_000 % 60).pad(2)}." +
        "${(ofDay % 1_000).pad(3)}Z"
}

private const val MILLIS_PER_DAY = 86_400_000L

private const val TIMESTAMP = "timestamp"
private const val LEVEL = "level"
private const val MESSAGE = "message"
private const val LOGGER = "logger"
private const val THREAD = "thread"
private const val ERROR = "error"

private val RESERVED_KEYS = setOf(TIMESTAMP, LEVEL, MESSAGE, LOGGER, THREAD, ERROR)
