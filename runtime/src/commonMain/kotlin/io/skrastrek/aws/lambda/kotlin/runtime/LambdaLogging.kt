package io.skrastrek.aws.lambda.kotlin.runtime

import io.github.oshai.kotlinlogging.Appender
import io.github.oshai.kotlinlogging.KLoggingEvent
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import io.skrastrek.aws.lambda.kotlin.core.LambdaLogContext
import io.skrastrek.aws.lambda.kotlin.core.LambdaLogLine
import io.skrastrek.aws.lambda.kotlin.core.LoggedError
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * How [LambdaNativeRuntime.init] sets up kotlin-logging. It runs before `create`, so the runtime's own lines (a
 * failed init, an unhandled exception) use it too.
 */
fun interface LambdaLogging {
    fun install()

    companion object {
        /**
         * From the function's environment, as Lambda sets it from its logging configuration: [Json] when
         * `AWS_LAMBDA_LOG_FORMAT` is `JSON`, [Text] otherwise. Read when installed.
         */
        fun fromEnvironment() = LambdaLogging { if (logFormatIsJson()) Json.install() else Text.install() }

        /** One [LambdaLogLine] per event, at the function's `AWS_LAMBDA_LOG_LEVEL`. */
        val Json = appender(LambdaJsonAppender)

        /** One [LambdaTextAppender] line per event. Lambda sets no log level for the Text format, so INFO. */
        val Text = appender(LambdaTextAppender)

        /**
         * Your appender, at the function's `AWS_LAMBDA_LOG_LEVEL`. kotlin-logging's startup message is turned off: it
         * is printed, not logged, so it would be the one line not in your appender's format.
         */
        fun appender(appender: Appender) =
            LambdaLogging {
                KotlinLoggingConfiguration.logStartupMessage = false
                KotlinLoggingConfiguration.direct.appender = appender
                KotlinLoggingConfiguration.direct.logLevel = lambdaLogLevel(getenv("AWS_LAMBDA_LOG_LEVEL"))
            }
    }
}

/**
 * Writes each kotlin-logging event to stdout as one [LambdaLogLine], with [LambdaLogContext] and the event's
 * payload as top-level keys.
 */
object LambdaJsonAppender : Appender {
    // Not `loggingEvent.timestamp`: on Native it is not an epoch time.
    override fun log(loggingEvent: KLoggingEvent) = println(lambdaLogLine(loggingEvent, Clock.System.now().toEpochMilliseconds()).encode())
}

/**
 * Writes each kotlin-logging event to stdout in the layout of Lambda's managed runtimes' text format:
 * `timestamp<TAB>requestId<TAB>LEVEL<TAB>message`, then every other [LambdaLogContext] and payload field as
 * `key=value`, then the stack trace.
 */
object LambdaTextAppender : Appender {
    override fun log(loggingEvent: KLoggingEvent) = println(lambdaTextLine(loggingEvent, Clock.System.now().toEpochMilliseconds()))
}

internal fun lambdaLogLine(
    event: KLoggingEvent,
    epochMillis: Long,
): LambdaLogLine =
    LambdaLogLine(
        timestamp = Instant.fromEpochMilliseconds(epochMillis),
        level = event.level.name,
        message = event.message,
        logger = loggerName(event.loggerName),
        fields = fieldsOf(event),
        error = event.cause?.let { LoggedError(it::class.qualifiedName ?: "Throwable", it.message, it.stackTraceToString()) },
    )

internal fun lambdaTextLine(
    event: KLoggingEvent,
    epochMillis: Long,
): String {
    val fields = fieldsOf(event)
    val others = fields.filterKeys { it != "requestId" }.entries.joinToString("") { " ${it.key}=${it.value}" }
    val trace = event.cause?.let { "\n${it.stackTraceToString()}" }.orEmpty()
    val line =
        "${Instant.fromEpochMilliseconds(epochMillis)}\t${fields["requestId"].orEmpty()}\t${event.level.name}\t" +
            "${event.message.orEmpty()}$others$trace"
    // Lambda makes each stdout line its own log event; a carriage return keeps a multi-line message, a stack
    // trace included, one event, as Lambda's Node.js runtime does.
    return line.trimEnd('\n').replace('\n', '\r')
}

/**
 * [name] as kotlin-logging's `logger {}` gives it on the JVM, the package and the file's name. On Native, a
 * `logger {}` at the top level of a file is named after the file's initialiser, `com.example.$init_global$Api.kt`.
 */
internal fun loggerName(name: String): String = initGlobal.matchEntire(name)?.destructured?.let { (pkg, file) -> pkg + file } ?: name

private val initGlobal = Regex("""(.*)\${'$'}init_global\${'$'}(.+)\.kt""")

private fun fieldsOf(event: KLoggingEvent): Map<String, String> =
    buildMap {
        putAll(LambdaLogContext.current())
        for ((key, value) in event.payload.orEmpty()) if (value != null) put(key, value.toString())
    }

/** `AWS_LAMBDA_LOG_LEVEL`, as Lambda names its levels; anything else, or none, is INFO. */
internal fun lambdaLogLevel(configured: String?): Level =
    when (configured?.uppercase()) {
        "TRACE" -> Level.TRACE
        "DEBUG" -> Level.DEBUG
        "WARN" -> Level.WARN
        "ERROR" -> Level.ERROR
        "FATAL" -> Level.ERROR
        else -> Level.INFO
    }

/** `AWS_LAMBDA_LOG_FORMAT`, which Lambda sets to `JSON` or `Text` from the function's logging configuration. */
internal fun logFormatIsJson(): Boolean = getenv("AWS_LAMBDA_LOG_FORMAT").equals("JSON", ignoreCase = true)
