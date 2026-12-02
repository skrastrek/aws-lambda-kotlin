package io.skrastrek.aws.lambda.kotlin.core

/**
 * Fields every log line written on this thread carries, on top of the line's own: the runtime adds `requestId`
 * for each invocation, and an application adds its own with [withLambdaLogContext]. Per thread, so a field set
 * for one invocation is gone when the next one starts.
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
 * The context does not follow a coroutine to another thread by itself. On the JVM, add
 * `LambdaLogContext.asContextElement()` to the coroutine context; on Kotlin/Native, where coroutines have no
 * per-thread hook, capture [LambdaLogContext.current] before switching and pass it here on the other side.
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
