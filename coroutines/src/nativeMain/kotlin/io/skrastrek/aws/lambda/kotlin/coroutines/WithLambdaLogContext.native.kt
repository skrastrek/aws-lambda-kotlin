package io.skrastrek.aws.lambda.kotlin.coroutines

import io.skrastrek.aws.lambda.kotlin.core.LambdaLogContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

internal actual fun logContextCarrier(
    fields: Map<String, String>,
    dispatcher: CoroutineDispatcher?,
): CoroutineContext = LogContextDispatcher(dispatcher.unwrapped() ?: Dispatchers.Default, fields)

private fun CoroutineDispatcher?.unwrapped() = (this as? LogContextDispatcher)?.delegate ?: this

/**
 * [delegate], with [fields] installed as the thread's [LambdaLogContext] around every block it runs, and the
 * thread's own put back after: the per-resumption hook Kotlin/Native coroutines lack.
 */
private class LogContextDispatcher(
    val delegate: CoroutineDispatcher,
    private val fields: Map<String, String>,
) : CoroutineDispatcher() {
    override fun isDispatchNeeded(context: CoroutineContext) = true

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) = delegate.dispatch(
        context,
        Runnable {
            val saved = LambdaLogContext.current()
            LambdaLogContext.replace(fields)
            try {
                block.run()
            } finally {
                LambdaLogContext.replace(saved)
            }
        },
    )
}
