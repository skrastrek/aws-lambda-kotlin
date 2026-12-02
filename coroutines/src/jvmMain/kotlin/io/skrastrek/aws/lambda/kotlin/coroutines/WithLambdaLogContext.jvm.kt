package io.skrastrek.aws.lambda.kotlin.coroutines

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.slf4j.MDCContext
import kotlin.coroutines.CoroutineContext

internal actual fun logContextCarrier(
    fields: Map<String, String>,
    dispatcher: CoroutineDispatcher?,
): CoroutineContext = MDCContext(fields)
