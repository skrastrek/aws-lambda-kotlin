package io.skrastrek.aws.lambda.kotlin.core

import org.slf4j.MDC

// SLF4J's MDC, so every SLF4J encoder renders the fields, and `MDCContext` carries them across coroutines.

@PublishedApi
internal actual fun currentLambdaLogContext(): Map<String, String> = MDC.getCopyOfContextMap().orEmpty()

@PublishedApi
internal actual fun replaceLambdaLogContext(fields: Map<String, String>) = MDC.setContextMap(fields)
