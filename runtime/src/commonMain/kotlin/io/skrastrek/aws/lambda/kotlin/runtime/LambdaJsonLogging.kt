package io.skrastrek.aws.lambda.kotlin.runtime

import io.github.oshai.kotlinlogging.Appender
import io.github.oshai.kotlinlogging.KLoggingEvent
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import io.skrastrek.aws.lambda.kotlin.core.LambdaLogContext
import io.skrastrek.aws.lambda.kotlin.core.LoggedError
import io.skrastrek.aws.lambda.kotlin.core.lambdaJsonLine
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock

/**
 * Writes each kotlin-logging event to stdout as one [lambdaJsonLine], with [LambdaLogContext] and the event's
 * payload as top-level keys.
 */
object LambdaJsonAppender : Appender {
    // Not `loggingEvent.timestamp`: on Native it is not an epoch time.
    override fun log(loggingEvent: KLoggingEvent) = println(lambdaJsonLine(loggingEvent, Clock.System.now().toEpochMilliseconds()))
}

internal fun lambdaJsonLine(
    event: KLoggingEvent,
    epochMillis: Long,
): JsonObject =
    lambdaJsonLine(
        epochMillis = epochMillis,
        level = event.level.name,
        message = event.message,
        logger = event.loggerName,
        context = LambdaLogContext.current() + event.payload.orEmpty().mapValues { it.value?.toString() },
        error = event.cause?.let { LoggedError(it::class.qualifiedName ?: "Throwable", it.message, it.stackTraceToString()) },
    )

/** `AWS_LAMBDA_LOG_LEVEL`, as Lambda names its levels; anything else is INFO. */
internal fun lambdaLogLevel(configured: String?): Level =
    when (configured?.uppercase()) {
        "TRACE" -> Level.TRACE
        "DEBUG" -> Level.DEBUG
        "WARN" -> Level.WARN
        "ERROR" -> Level.ERROR
        "FATAL" -> Level.ERROR
        else -> Level.INFO
    }

/**
 * Points kotlin-logging's direct configuration at [LambdaJsonAppender], at the function's `AWS_LAMBDA_LOG_LEVEL`.
 * [LambdaNativeRuntime.init] calls it when the function's log format is JSON; call it yourself only to install it
 * in other cases. On the JVM, kotlin-logging goes through SLF4J and this has no effect.
 */
fun installLambdaJsonLogging() {
    KotlinLoggingConfiguration.direct.appender = LambdaJsonAppender
    KotlinLoggingConfiguration.direct.logLevel = lambdaLogLevel(getenv("AWS_LAMBDA_LOG_LEVEL"))
}

/** `AWS_LAMBDA_LOG_FORMAT`, which Lambda sets to `JSON` or `Text` from the function's logging configuration. */
internal fun logFormatIsJson(): Boolean = getenv("AWS_LAMBDA_LOG_FORMAT").equals("JSON", ignoreCase = true)
