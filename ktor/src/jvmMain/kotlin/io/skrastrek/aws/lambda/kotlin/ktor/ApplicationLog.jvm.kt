package io.skrastrek.aws.lambda.kotlin.ktor

import io.ktor.util.logging.KtorSimpleLogger
import io.ktor.util.logging.Logger

internal actual fun applicationLog(): Logger = KtorSimpleLogger(APPLICATION_LOG_NAME)
