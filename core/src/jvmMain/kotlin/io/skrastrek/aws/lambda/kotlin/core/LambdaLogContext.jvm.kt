package io.skrastrek.aws.lambda.kotlin.core

private val context = ThreadLocal.withInitial<Map<String, String>> { emptyMap() }

@PublishedApi
internal actual fun currentLambdaLogContext(): Map<String, String> = context.get()

@PublishedApi
internal actual fun replaceLambdaLogContext(fields: Map<String, String>) = context.set(fields)
