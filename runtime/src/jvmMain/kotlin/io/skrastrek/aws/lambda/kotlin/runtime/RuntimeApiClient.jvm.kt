package io.skrastrek.aws.lambda.kotlin.runtime

import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import kotlinx.io.Sink
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublisher
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse.BodyHandlers
import kotlin.jvm.optionals.getOrNull

internal actual class RuntimeApiClient actual constructor(
    private val baseUrl: String,
) {
    private val http: HttpClient = HttpClient.newHttpClient()

    actual suspend fun next(): Invocation =
        withContext(IO) {
            val response =
                http.send(
                    HttpRequest.newBuilder(URI.create("$baseUrl/invocation/next")).GET().build(),
                    BodyHandlers.ofByteArray(),
                )
            checkStatus("invocation/next", 200, response.statusCode()) { response.body().decodeToString() }
            val headers = response.headers()
            Invocation(
                requestId = headers.firstValue("Lambda-Runtime-Aws-Request-Id").get(),
                deadlineMs = headers.firstValue("Lambda-Runtime-Deadline-Ms").getOrNull()?.toLong(),
                invokedFunctionArn = headers.firstValue("Lambda-Runtime-Invoked-Function-Arn").getOrNull(),
                body = response.body(),
                traceId = headers.firstValue("Lambda-Runtime-Trace-Id").getOrNull(),
            )
        }

    actual suspend fun respond(
        requestId: String,
        body: ByteArray,
    ) = post("invocation/$requestId/response", BodyPublishers.ofByteArray(body), "Content-Type" to "application/json")

    actual suspend fun respondStreaming(
        requestId: String,
        write: suspend (Sink) -> Unit,
    ) = postStreaming(baseUrl, requestId, write)

    actual suspend fun error(
        requestId: String,
        json: String,
    ) = post(
        "invocation/$requestId/error",
        BodyPublishers.ofString(json),
        "Content-Type" to "application/json",
        "Lambda-Runtime-Function-Error-Type" to "Unhandled",
    )

    actual suspend fun initError(json: String) =
        post(
            "init/error",
            BodyPublishers.ofString(json),
            "Content-Type" to "application/json",
            "Lambda-Runtime-Function-Error-Type" to "Unhandled",
        )

    private suspend fun post(
        path: String,
        body: BodyPublisher,
        vararg headers: Pair<String, String>,
    ) {
        withContext(IO) {
            val request = HttpRequest.newBuilder(URI.create("$baseUrl/$path")).POST(body)
            headers.forEach { (name, value) -> request.header(name, value) }
            val response = http.send(request.build(), BodyHandlers.ofString())
            checkStatus(path, 202, response.statusCode()) { response.body() }
        }
    }
}

internal actual suspend fun connect(
    host: String,
    port: Int,
): RawConnection = withContext(IO) { SocketConnection(Socket(host, port)) }

private class SocketConnection(
    private val socket: Socket,
) : RawConnection {
    private val output = socket.getOutputStream().buffered()

    override suspend fun write(bytes: ByteArray) = withContext(IO) { output.write(bytes) }

    override suspend fun flush() = withContext(IO) { output.flush() }

    override suspend fun readLine(): String = withContext(IO) { socket.getInputStream().bufferedReader().readLine().orEmpty() }

    override fun close() = socket.close()
}

internal actual fun getenv(name: String): String? = System.getenv(name)

internal actual fun setTraceId(traceId: String?) {
    if (traceId ==
        null
    ) {
        System.clearProperty("com.amazonaws.xray.traceHeader")
    } else {
        System.setProperty("com.amazonaws.xray.traceHeader", traceId)
    }
}

internal actual fun isFatal(e: Throwable): Boolean = e is VirtualMachineError || e is java.io.IOError
