package io.skrastrek.aws.lambda.kotlin.coroutines

import io.skrastrek.aws.lambda.kotlin.core.LambdaLogContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

/**
 * [withContext] that keeps the log context: [block] and every coroutine it starts log with this thread's
 * [LambdaLogContext] plus [fields], on whichever thread they run, `requestId` included. Use it wherever you would
 * switch dispatcher with `withContext`:
 *
 * ```
 * withLambdaLogContext(Dispatchers.IO, "orderId" to order.id) { store(order) }
 * ```
 *
 * A null or blank field is left out. On the JVM the fields travel as SLF4J's MDC through `MDCContext`, so a plain
 * `withContext` further in keeps them too; on Kotlin/Native, whose coroutines have no per-thread hook, the
 * dispatcher is wrapped to install them each time a coroutine resumes, so switch again with this function rather
 * than `withContext`.
 */
suspend fun <T> withLambdaLogContext(
    context: CoroutineContext,
    vararg fields: Pair<String, String?>,
    block: suspend CoroutineScope.() -> T,
): T {
    val carried = LambdaLogContext.current() + buildMap { for ((key, value) in fields) if (!value.isNullOrBlank()) put(key, value) }
    val dispatcher = context[ContinuationInterceptor] ?: currentCoroutineContext()[ContinuationInterceptor]
    return withContext(context + logContextCarrier(carried, dispatcher as? CoroutineDispatcher), block)
}

/** What carries [fields] to every thread a coroutine resumes on, given the [dispatcher] it will run on. */
internal expect fun logContextCarrier(
    fields: Map<String, String>,
    dispatcher: CoroutineDispatcher?,
): CoroutineContext
