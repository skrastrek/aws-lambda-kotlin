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
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.RequestCookies
import io.ktor.server.response.ResponseHeaders
import io.ktor.util.Attributes
import io.ktor.util.pipeline.execute
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.toByteArray
import io.skrastrek.aws.lambda.kotlin.core.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

internal class LambdaHttpResponse(
    val status: HttpStatusCode,
    val headers: Headers,
    val body: ByteArray,
)

/**
 * Runs a Ktor application in-process: no sockets, every request comes from [handle].
 *
 * The application starts on the first request rather than on construction, since Ktor modules are
 * `suspend` and a handler is constructed outside any coroutine.
 */
internal class KtorLambdaServer(
    module: suspend Application.() -> Unit,
) {
    private val server = embeddedServer(LambdaEngine, module = module)
    private val startMutex = Mutex()
    private var started = false

    suspend fun handle(
        request: LambdaHttpRequest,
        context: Context,
        attributes: Attributes.() -> Unit,
    ): LambdaHttpResponse {
        startMutex.withLock {
            if (!started) {
                server.startSuspend()
                started = true
            }
        }
        return server.engine.handle(request) {
            put(LambdaContextKey, context)
            attributes()
        }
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

        suspend fun handle(
            request: LambdaHttpRequest,
            attributes: Attributes.() -> Unit,
        ): LambdaHttpResponse =
            coroutineScope {
                val call = LambdaCall(applicationProvider(), request, coroutineContext)
                call.attributes.attributes()
                // The body is collected concurrently: a write larger than the channel's buffer suspends until read.
                val body = async { call.response.body.toByteArray() }
                pipeline.execute(call)
                call.response.body.flushAndClose()
                LambdaHttpResponse(
                    status = call.response.status() ?: HttpStatusCode.OK,
                    headers = call.response.headers.allValues(),
                    body = body.await(),
                )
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

    override val headers =
        object : ResponseHeaders() {
            private val builder = HeadersBuilder()

            // The whole body goes back in one payload, so chunked framing has no meaning.
            override val managedByEngineHeaders = setOf(HttpHeaders.TransferEncoding)

            override fun engineAppendHeader(
                name: String,
                value: String,
            ) = builder.append(name, value)

            override fun getEngineHeaderNames() = builder.names().toList()

            override fun getEngineHeaderValues(name: String) = builder.getAll(name).orEmpty()
        }

    override suspend fun responseChannel(): ByteWriteChannel = body

    override fun setStatus(statusCode: HttpStatusCode) = Unit

    override suspend fun respondUpgrade(upgrade: OutgoingContent.ProtocolUpgrade) =
        throw UnsupportedOperationException("API Gateway Lambda proxy integrations cannot upgrade the connection")
}
