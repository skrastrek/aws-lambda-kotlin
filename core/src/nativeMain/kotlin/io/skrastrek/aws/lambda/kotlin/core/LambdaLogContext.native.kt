package io.skrastrek.aws.lambda.kotlin.core

import kotlin.native.concurrent.ThreadLocal

@ThreadLocal
private var context: Map<String, String> = emptyMap()

@PublishedApi
internal actual fun currentLambdaLogContext(): Map<String, String> = context

@PublishedApi
internal actual fun replaceLambdaLogContext(fields: Map<String, String>) {
    context = fields
}
