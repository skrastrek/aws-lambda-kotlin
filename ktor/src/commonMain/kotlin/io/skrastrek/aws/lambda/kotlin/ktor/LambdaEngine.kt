package io.skrastrek.aws.lambda.kotlin.ktor

import io.ktor.events.Events
import io.ktor.http.Headers
import io.ktor.http.HeadersBuilder
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.RequestConnectionPoint
import io.ktor.http.content.OutgoingContent
import io.ktor.http.parseQueryString
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationEnvironment
import io.ktor.server.application.PipelineCall
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.ApplicationEngineFactory
import io.ktor.server.engine.BaseApplicationCall
import io.ktor.server.engine.BaseApplicationEngine
import io.ktor.server.engine.BaseApplicationRequest
import io.ktor.server.engine.BaseApplicationResponse
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.RequestCookies
import io.ktor.server.response.ResponseHeaders
import io.ktor.util.Attributes
import io.ktor.util.pipeline.execute
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.skrastrek.aws.lambda.kotlin.core.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext

/** An HTTP request decoded from a Lambda event, independent of which API Gateway payload carried it. */
internal class LambdaHttpRequest(
    val method: String,
    val path: String,
    val rawQuery: String,
    val headers: Headers,
    val body: ByteArray,
    val version: String,
    val remoteAddress: String,
)

/** A response whose status and headers are final; [body] is still being written while the route runs. */
internal class LambdaHttpResponse(
    val status: HttpStatusCode,
    val headers: Headers,
    val body: ByteReadChannel,
)

/**
 * Runs a Ktor application in-process: no sockets, every request comes from [handle].
 *
 * The application starts in [start], not on construction, since Ktor modules are `suspend` and a handler is
 * constructed outside any coroutine. The handlers call it from `initialize`, in Lambda's init phase, and [handle]
 * calls it in case that never ran, as on Lambda's managed Java runtime. Ktor's own lines go to [applicationLog].
 *
 * The server is built in [start] too: Ktor times its "Application started" line from the engine's construction, so
 * an engine built with the handler would also count the time the sandbox waited for its first request.
 */
internal class KtorLambdaServer(
    private val module: suspend Application.() -> Unit,
) {
    private val startMutex = Mutex()
    private var server: EmbeddedServer<LambdaEngine.Engine, BaseApplicationEngine.Configuration>? = null

    suspend fun start() =
        startMutex.withLock {
            server ?: embeddedServer(LambdaEngine, applicationEnvironment { log = applicationLog() }, module = module).also {
                it.startSuspend()
                server = it
            }
        }

    suspend fun handle(
        request: LambdaHttpRequest,
        context: Context,
        attributes: Attributes.() -> Unit,
        respond: suspend (LambdaHttpResponse) -> Unit,
    ) {
        start().engine.handle(request, {
            put(LambdaContextKey, context)
            attributes()
        }, respond)
    }
}

internal object LambdaEngine : ApplicationEngineFactory<LambdaEngine.Engine, BaseApplicationEngine.Configuration> {
    override fun configuration(configure: BaseApplicationEngine.Configuration.() -> Unit) =
        BaseApplicationEngine.Configuration().apply(configure)

    override fun create(
        environment: ApplicationEnvironment,
        monitor: Events,
        developmentMode: Boolean,
        configuration: BaseApplicationEngine.Configuration,
        applicationProvider: () -> Application,
    ) = Engine(environment, monitor, developmentMode, applicationProvider)

    class Engine(
        environment: ApplicationEnvironment,
        monitor: Events,
        developmentMode: Boolean,
        private val applicationProvider: () -> Application,
    ) : BaseApplicationEngine(environment, monitor, developmentMode) {
        override fun start(wait: Boolean): ApplicationEngine {
            resolvedConnectorsDeferred.complete(emptyList())
            return this
        }

        override fun stop(
            gracePeriodMillis: Long,
            timeoutMillis: Long,
        ) = Unit

        /**
         * Runs the call and passes its response to [respond] as soon as the status and headers are final: when the
         * route starts the body, or when it finishes without one. [respond] runs concurrently with the route, since
         * a write larger than the channel's buffer suspends until read.
         */
        suspend fun handle(
            request: LambdaHttpRequest,
            attributes: Attributes.() -> Unit,
            respond: suspend (LambdaHttpResponse) -> Unit,
        ) = coroutineScope {
            val call = LambdaCall(applicationProvider(), request, coroutineContext)
            call.attributes.attributes()
            val response = call.response
            launch {
                response.committed.await()
                respond(LambdaHttpResponse(response.status() ?: HttpStatusCode.OK, response.headers.allValues(), response.body))
            }
            pipeline.execute(call)
            response.committed.complete(Unit)
            response.body.flushAndClose()
        }
    }
}

private class LambdaCall(
    application: Application,
    request: LambdaHttpRequest,
    override val coroutineContext: CoroutineContext,
) : BaseApplicationCall(application) {
    override val request = LambdaRequest(this, request)
    override val response = LambdaResponse(this)

    init {
        putResponseAttribute()
    }
}

private class LambdaRequest(
    call: PipelineCall,
    request: LambdaHttpRequest,
) : BaseApplicationRequest(call) {
    override val engineHeaders = request.headers
    override val engineReceiveChannel = ByteReadChannel(request.body)
    override val queryParameters = parseQueryString(request.rawQuery)
    override val rawQueryParameters = parseQueryString(request.rawQuery, decode = false)
    override val cookies = RequestCookies(this)
    override val local = LambdaConnectionPoint(request)
}

private class LambdaConnectionPoint(
    request: LambdaHttpRequest,
) : RequestConnectionPoint {
    // API Gateway terminates TLS and forwards these; they describe what the client connected to.
    override val scheme = request.headers["X-Forwarded-Proto"] ?: "https"
    override val serverPort = request.headers["X-Forwarded-Port"]?.toIntOrNull() ?: 443
    override val serverHost = request.headers[HttpHeaders.Host] ?: "localhost"
    override val localPort get() = serverPort
    override val localHost get() = serverHost
    override val localAddress get() = serverHost
    override val version = request.version
    override val uri = if (request.rawQuery.isEmpty()) request.path else "${request.path}?${request.rawQuery}"
    override val method = HttpMethod.parse(request.method)
    override val remoteHost = request.remoteAddress
    override val remotePort = 0
    override val remoteAddress = request.remoteAddress

    @Deprecated("Use localPort or serverPort instead", level = DeprecationLevel.ERROR)
    override val port get() = serverPort

    @Deprecated("Use localHost or serverHost instead", level = DeprecationLevel.ERROR)
    override val host get() = serverHost
}

private class LambdaResponse(
    call: PipelineCall,
) : BaseApplicationResponse(call) {
    val body = ByteChannel()

    /** Completed once the status and headers can no longer change. */
    val committed = CompletableDeferred<Unit>()

    override val headers =
        object : ResponseHeaders() {
            private val builder = HeadersBuilder()

            // The body goes back in the Lambda payload or stream, never with HTTP framing of its own.
            override val managedByEngineHeaders = setOf(HttpHeaders.TransferEncoding)

            override fun engineAppendHeader(
                name: String,
                value: String,
            ) = builder.append(name, value)

            override fun getEngineHeaderNames() = builder.names().toList()

            override fun getEngineHeaderValues(name: String) = builder.getAll(name).orEmpty()
        }

    // Ktor commits the status and headers before it asks for the channel.
    override suspend fun responseChannel(): ByteWriteChannel = body.also { committed.complete(Unit) }

    override fun setStatus(statusCode: HttpStatusCode) = Unit

    override suspend fun respondUpgrade(upgrade: OutgoingContent.ProtocolUpgrade) =
        throw UnsupportedOperationException("API Gateway Lambda proxy integrations cannot upgrade the connection")
}
