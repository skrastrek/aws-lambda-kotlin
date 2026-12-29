package io.skrastrek.aws.lambda.kotlin.ktor

import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.util.logging.LogLevel
import io.ktor.util.logging.Logger

internal actual fun applicationLog(): Logger = KotlinLoggingKtorLogger(KotlinLogging.logger(APPLICATION_LOG_NAME))

/** A Ktor [Logger] that writes through a kotlin-logging [KLogger], at its level. */
internal class KotlinLoggingKtorLogger(
    private val logger: KLogger,
) : Logger {
    override val level: LogLevel
        get() =
            when {
                logger.isTraceEnabled() -> LogLevel.TRACE
                logger.isDebugEnabled() -> LogLevel.DEBUG
                logger.isInfoEnabled() -> LogLevel.INFO
                logger.isWarnEnabled() -> LogLevel.WARN
                else -> LogLevel.ERROR
            }

    override fun error(message: String) = logger.error { message }

    override fun error(
        message: String,
        cause: Throwable,
    ) = logger.error(cause) { message }

    override fun warn(message: String) = logger.warn { message }

    override fun warn(
        message: String,
        cause: Throwable,
    ) = logger.warn(cause) { message }

    override fun info(message: String) = logger.info { message }

    override fun info(
        message: String,
        cause: Throwable,
    ) = logger.info(cause) { message }

    override fun debug(message: String) = logger.debug { message }

    override fun debug(
        message: String,
        cause: Throwable,
    ) = logger.debug(cause) { message }

    override fun trace(message: String) = logger.trace { message }

    override fun trace(
        message: String,
        cause: Throwable,
    ) = logger.trace(cause) { message }
}
