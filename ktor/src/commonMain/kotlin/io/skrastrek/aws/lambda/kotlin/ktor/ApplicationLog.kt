package io.skrastrek.aws.lambda.kotlin.ktor

import io.ktor.util.logging.Logger

/** The name Ktor gives its application's log. */
internal const val APPLICATION_LOG_NAME = "io.ktor.server.Application"

/**
 * The application's log, `Application.log`, through which Ktor also writes its own lines (the application started,
 * or failed to start): on the JVM, SLF4J's, as kotlin-logging's is; on Native, kotlin-logging's, so it uses the
 * function's logging setup rather than Ktor's own text lines on stdout.
 */
internal expect fun applicationLog(): Logger
