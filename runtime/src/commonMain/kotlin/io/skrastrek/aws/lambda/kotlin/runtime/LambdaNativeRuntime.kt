package io.skrastrek.aws.lambda.kotlin.runtime

import io.github.oshai.kotlinlogging.KotlinLogging
import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.core.LambdaLogger
import io.skrastrek.aws.lambda.kotlin.core.RequestStreamHandler
import io.skrastrek.aws.lambda.kotlin.core.withLambdaLogContext
import io.skrastrek.aws.lambda.kotlin.coroutines.InitializingHandler
import io.skrastrek.aws.lambda.kotlin.coroutines.SuspendingRequestStreamHandler
import io.skrastrek.aws.lambda.kotlin.coroutines.asSuspending
import kotlinx.coroutines.runBlocking
import kotlinx.io.Buffer
import kotlinx.io.Sink
import kotlinx.io.readByteArray
import kotlin.time.Clock

private fun runtimeApiBaseUrl() = "http://${getenv("AWS_LAMBDA_RUNTIME_API")}/2018-06-01/runtime"

/** Called with an exception the handler threw, before it is reported to the Runtime API. */
typealias UnhandledExceptionListener = (exception: Throwable, context: Context) -> Unit

/** The kotlin-logging logger [logUnhandledException] writes through; configure its output in your logging setup. */
const val RUNTIME_LOGGER_NAME = "io.skrastrek.aws.lambda.kotlin.runtime.LambdaNativeRuntime"

/**
 * The default [UnhandledExceptionListener]: logs the exception at ERROR through kotlin-logging, with the request id
 * as payload, so the application's logging setup decides the format.
 */
val logUnhandledException: UnhandledExceptionListener = { e, context ->
    KotlinLogging.logger(RUNTIME_LOGGER_NAME).atError {
        message = "Unhandled exception in Lambda handler"
        cause = e
        payload = mapOf("requestId" to context.awsRequestId)
    }
}

/**
 * A custom runtime that polls the Lambda Runtime API and passes each event to [handler].
 *
 * Blocking handlers are accepted through the secondary constructors and run on IO. Suspending
 * handlers are used as-is, so an invocation that awaits IO releases its thread.
 *
 * A handler exception is passed to `onUnhandledException`, then reported to the Runtime API. The
 * default, [logUnhandledException], logs it through kotlin-logging; pass your own listener to handle
 * it differently, or `{ _, _ -> }` to log nothing.
 */
sealed class LambdaNativeRuntime(
    protected val handler: SuspendingRequestStreamHandler,
    runtimeApiBaseUrl: String,
    private val onUnhandledException: UnhandledExceptionListener,
) {
    internal val client = RuntimeApiClient(runtimeApiBaseUrl)

    fun start(): Unit =
        runBlocking {
            while (true) {
                val invocation = client.next()
                setTraceId(invocation.traceId)
                val context = InvocationContext(invocation)
                withLambdaLogContext("requestId" to invocation.requestId) {
                    try {
                        respond(invocation, context)
                    } catch (e: Throwable) {
                        // A handler's Error (NotImplementedError from TODO(), StackOverflowError) is reported as an
                        // Exception is: uncaught, it would end the process with only Runtime.ExitError recorded.
                        val cause = (e as? ResponseStarted)?.cause ?: e
                        // A listener that throws must not stop the error report, or the runtime loop with it.
                        runCatching { onUnhandledException(cause, context) }
                        if (cause is RuntimeApiException && cause.isNonRecoverable) throw cause
                        // A failure of /error itself ends the process, as in AWS's Java runtime client.
                        if (e !is ResponseStarted) {
                            client.error(invocation.requestId, ErrorRequest.of(cause).toJson())
                        }
                        // As AWS's Java runtime client does: after a fatal error the process is not fit to run another invocation.
                        if (isFatal(cause)) throw cause
                    }
                }
            }
        }

    internal abstract suspend fun respond(
        invocation: Invocation,
        context: Context,
    )

    companion object {
        /**
         * Runs [create], which builds the runtime and its handler, then the handler's [InitializingHandler.initialize]
         * if it is one, so its work runs in Lambda's init phase. An exception from either is logged, reported to the Runtime
         * API's init error endpoint and rethrown to end the process: Lambda then records its type and message,
         * where a bare exit records only `Runtime.ExitError`.
         *
         * [logging] is installed first, so every line, this runtime's own included, uses it. The default writes
         * JSON Lambda can filter by level when the function's log format is JSON, and Lambda's text layout
         * otherwise.
         *
         * ```
         * fun main() = LambdaNativeRuntime.init { LambdaNativeRuntime.BufferedResponse(MyHandler()) }.start()
         * ```
         */
        fun <R : LambdaNativeRuntime> init(
            runtimeApiBaseUrl: String = runtimeApiBaseUrl(),
            logging: LambdaLogging = LambdaLogging.fromEnvironment(),
            create: () -> R,
        ): R {
            logging.install()
            return try {
                create().also { runtime ->
                    (runtime.handler as? InitializingHandler)?.let { runBlocking { it.initialize() } }
                }
            } catch (e: Throwable) {
                KotlinLogging.logger(RUNTIME_LOGGER_NAME).error(e) { "Lambda handler failed to initialise" }
                runBlocking {
                    runCatching {
                        RuntimeApiClient(runtimeApiBaseUrl).initError(ErrorRequest.of(e).toJson())
                    }.onFailure(e::addSuppressed)
                }
                throw e
            }
        }
    }

    class BufferedResponse(
        handler: SuspendingRequestStreamHandler,
        runtimeApiBaseUrl: String = runtimeApiBaseUrl(),
        onUnhandledException: UnhandledExceptionListener = logUnhandledException,
    ) : LambdaNativeRuntime(handler, runtimeApiBaseUrl, onUnhandledException) {
        constructor(
            handler: RequestStreamHandler,
            runtimeApiBaseUrl: String = runtimeApiBaseUrl(),
            onUnhandledException: UnhandledExceptionListener = logUnhandledException,
        ) : this(handler.asSuspending(), runtimeApiBaseUrl, onUnhandledException)

        override suspend fun respond(
            invocation: Invocation,
            context: Context,
        ) {
            val output = Buffer()
            handler.handle(invocation.event(), output, context)
            client.respond(invocation.requestId, output.readByteArray())
        }
    }

    class StreamResponse(
        handler: SuspendingRequestStreamHandler,
        runtimeApiBaseUrl: String = runtimeApiBaseUrl(),
        onUnhandledException: UnhandledExceptionListener = logUnhandledException,
    ) : LambdaNativeRuntime(handler, runtimeApiBaseUrl, onUnhandledException) {
        constructor(
            handler: RequestStreamHandler,
            runtimeApiBaseUrl: String = runtimeApiBaseUrl(),
            onUnhandledException: UnhandledExceptionListener = logUnhandledException,
        ) : this(handler.asSuspending(), runtimeApiBaseUrl, onUnhandledException)

        override suspend fun respond(
            invocation: Invocation,
            context: Context,
        ) = client.respondStreaming(invocation.requestId) { handler.handle(invocation.event(), it, context) }
    }
}

internal class Invocation(
    val requestId: String,
    val deadlineMs: Long?,
    val invokedFunctionArn: String?,
    val body: ByteArray,
    /** The X-Ray trace header, `Lambda-Runtime-Trace-Id`. */
    val traceId: String? = null,
) {
    fun event() = Buffer().apply { write(body) }
}

/** The platform's HTTP client for the Lambda Runtime API. Every call throws [RuntimeApiException] on an unexpected status. */
internal expect class RuntimeApiClient(
    baseUrl: String,
) {
    /** Long-polls for the next event. Throws if the response carries no request id. */
    suspend fun next(): Invocation

    suspend fun respond(
        requestId: String,
        body: ByteArray,
    )

    /** Streams the response while [write] produces it; any failure once it has begun is thrown as [ResponseStarted]. */
    suspend fun respondStreaming(
        requestId: String,
        write: suspend (Sink) -> Unit,
    )

    suspend fun error(
        requestId: String,
        json: String,
    )

    suspend fun initError(json: String)
}

internal expect fun getenv(name: String): String?

/**
 * Hands the invocation's trace header to tracing SDKs in the function, or clears the previous invocation's: the
 * `_X_AMZN_TRACE_ID` environment variable on Native, as the Runtime API docs ask of a custom runtime, and the
 * `com.amazonaws.xray.traceHeader` system property on the JVM, as AWS's Java runtime client sets it.
 */
internal expect fun setTraceId(traceId: String?)

/** A JVM VirtualMachineError or IOError: the process should end after the error is reported. */
internal expect fun isFatal(e: Throwable): Boolean

private class InvocationContext(
    private val invocation: Invocation,
) : Context {
    override val awsRequestId get() = invocation.requestId
    override val logGroupName get() = getenv("AWS_LAMBDA_LOG_GROUP_NAME").orEmpty()
    override val logStreamName get() = getenv("AWS_LAMBDA_LOG_STREAM_NAME").orEmpty()
    override val functionName get() = getenv("AWS_LAMBDA_FUNCTION_NAME").orEmpty()
    override val functionVersion get() = getenv("AWS_LAMBDA_FUNCTION_VERSION") ?: $$"$LATEST"
    override val invokedFunctionArn get() = invocation.invokedFunctionArn.orEmpty()
    override val memoryLimitInMB get() = getenv("AWS_LAMBDA_FUNCTION_MEMORY_SIZE")?.toInt() ?: 128
    override val remainingTimeInMillis
        get() = ((invocation.deadlineMs ?: 0L) - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(0).toInt()
    override val logger = LambdaLogger(::println)
}
