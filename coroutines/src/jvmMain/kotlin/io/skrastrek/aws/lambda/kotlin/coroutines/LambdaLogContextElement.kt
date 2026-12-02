package io.skrastrek.aws.lambda.kotlin.coroutines

import io.skrastrek.aws.lambda.kotlin.core.LambdaLogContext
import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * [fields] as a coroutine context element: every thread the coroutine resumes on gets them as its
 * [LambdaLogContext], and gets its own back when the coroutine leaves.
 *
 * ```
 * withContext(Dispatchers.IO + LambdaLogContext.asContextElement()) { logger.info { "…" } } // carries requestId
 * ```
 *
 * JVM only: Kotlin/Native coroutines have no per-thread hook.
 */
fun LambdaLogContext.asContextElement(fields: Map<String, String> = current()): CoroutineContext.Element = LambdaLogContextElement(fields)

private class LambdaLogContextElement(
    private val fields: Map<String, String>,
) : AbstractCoroutineContextElement(Key),
    ThreadContextElement<Map<String, String>> {
    companion object Key : CoroutineContext.Key<LambdaLogContextElement>

    override fun updateThreadContext(context: CoroutineContext): Map<String, String> =
        LambdaLogContext.current().also { LambdaLogContext.replace(fields) }

    override fun restoreThreadContext(
        context: CoroutineContext,
        oldState: Map<String, String>,
    ) = LambdaLogContext.replace(oldState)
}
