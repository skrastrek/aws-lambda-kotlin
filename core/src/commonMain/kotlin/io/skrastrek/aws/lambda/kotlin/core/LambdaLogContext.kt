package io.skrastrek.aws.lambda.kotlin.core

/**
 * Fields every log line written on this thread carries, on top of the line's own: the runtime adds `requestId`
 * for each invocation, and an application adds its own with [withLambdaLogContext]. Per thread, so a field set
 * for one invocation is gone when the next one starts. On the JVM it is SLF4J's MDC.
 */
object LambdaLogContext {
    fun current(): Map<String, String> = currentLambdaLogContext()

    /**
     * Replaces this thread's fields with [fields]. For code that moves the context between threads, such as a
     * coroutine context element; elsewhere prefer [withLambdaLogContext], which restores what was there.
     */
    fun replace(fields: Map<String, String>) = replaceLambdaLogContext(fields)
}

/**
 * Runs [body] with [fields] added to [LambdaLogContext], then restores exactly what was there: an inner scope
 * overrides a field and puts the outer value back on exit. A null or blank value is left out rather than logged
 * as `null`. `inline`, so [body] may suspend.
 *
 * In a coroutine, a field set here holds only until the coroutine next resumes on another thread. To add
 * fields there, or to switch dispatcher, use the suspending `withLambdaLogContext(context, …)` from the
 * coroutines module, which carries them to every thread.
 */
inline fun <T> withLambdaLogContext(
    vararg fields: Pair<String, String?>,
    body: () -> T,
): T = withLambdaLogContext(fields.toMap(), body)

inline fun <T> withLambdaLogContext(
    fields: Map<String, String?>,
    body: () -> T,
): T {
    val added = buildMap { for ((key, value) in fields) if (!value.isNullOrBlank()) put(key, value) }
    if (added.isEmpty()) return body()
    val saved = LambdaLogContext.current()
    LambdaLogContext.replace(saved + added)
    try {
        return body()
    } finally {
        LambdaLogContext.replace(saved)
    }
}

@PublishedApi
internal expect fun currentLambdaLogContext(): Map<String, String>

@PublishedApi
internal expect fun replaceLambdaLogContext(fields: Map<String, String>)
