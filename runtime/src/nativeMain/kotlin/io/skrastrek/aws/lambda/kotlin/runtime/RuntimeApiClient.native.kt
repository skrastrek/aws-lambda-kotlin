package io.skrastrek.aws.lambda.kotlin.runtime

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.TextContent
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readLine
import io.ktor.utils.io.writeFully
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.io.Sink

internal actual class RuntimeApiClient actual constructor(
    private val baseUrl: String,
) {
    // requestTimeout = 0 disables the timeout: /invocation/next long-polls until an event arrives.
    private val http = HttpClient(CIO) { engine { requestTimeout = 0 } }

    actual suspend fun next(): Invocation {
        val response = http.get("$baseUrl/invocation/next")
        checkStatus("invocation/next", 200, response.status.value) { response.bodyAsText() }
        return Invocation(
            requestId = checkNotNull(response.headers["Lambda-Runtime-Aws-Request-Id"]) { "Missing Lambda-Runtime-Aws-Request-Id" },
            deadlineMs = response.headers["Lambda-Runtime-Deadline-Ms"]?.toLong(),
            invokedFunctionArn = response.headers["Lambda-Runtime-Invoked-Function-Arn"],
            body = response.bodyAsBytes(),
            traceId = response.headers["Lambda-Runtime-Trace-Id"],
        )
    }

    actual suspend fun respond(
        requestId: String,
        body: ByteArray,
    ) = http
        .post("$baseUrl/invocation/$requestId/response") { setBody(ByteArrayContent(body, ContentType.Application.Json)) }
        .accepted("invocation/$requestId/response")

    actual suspend fun respondStreaming(
        requestId: String,
        write: suspend (Sink) -> Unit,
    ) = postStreaming(baseUrl, requestId, write)

    actual suspend fun error(
        requestId: String,
        json: String,
    ) = http
        .post("$baseUrl/invocation/$requestId/error") {
            header("Lambda-Runtime-Function-Error-Type", "Unhandled")
            setBody(TextContent(json, ContentType.Application.Json))
        }.accepted("invocation/$requestId/error")

    actual suspend fun initError(json: String) =
        http
            .post("$baseUrl/init/error") {
                header("Lambda-Runtime-Function-Error-Type", "Unhandled")
                setBody(TextContent(json, ContentType.Application.Json))
            }.accepted("init/error")

    private suspend fun HttpResponse.accepted(endpoint: String) = checkStatus(endpoint, 202, status.value) { bodyAsText() }
}

private val selector by lazy { SelectorManager(Dispatchers.IO) }

internal actual suspend fun connect(
    host: String,
    port: Int,
): RawConnection = KtorConnection(aSocket(selector).tcp().connect(host, port))

private class KtorConnection(
    private val socket: Socket,
) : RawConnection {
    private val output = socket.openWriteChannel()
    private val input = socket.openReadChannel()

    override suspend fun write(bytes: ByteArray) = output.writeFully(bytes)

    override suspend fun flush() = output.flush()

    override suspend fun readLine(): String = input.readLine().orEmpty()

    override fun close() = socket.close()
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun getenv(name: String): String? = platform.posix.getenv(name)?.toKString()

@OptIn(ExperimentalForeignApi::class)
internal actual fun setTraceId(traceId: String?) {
    if (traceId == null) platform.posix.unsetenv("_X_AMZN_TRACE_ID") else platform.posix.setenv("_X_AMZN_TRACE_ID", traceId, 1)
}

internal actual fun isFatal(e: Throwable): Boolean = false
