package io.skrastrek.aws.lambda.kotlin.runtime

import com.sun.net.httpserver.Headers
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A Runtime API on localhost for the runtime to poll. */
internal class FakeRuntimeApi : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress(0), 0).apply { start() }

    val baseUrl get() = "http://localhost:${server.address.port}/2018-06-01/runtime"

    class Request(
        val body: String,
        val headers: Headers,
    )

    /** Serves one invocation from `/invocation/next`, then answers 500 so the runtime loop ends. */
    fun serveOnce(
        requestId: String,
        event: String = "{}",
        traceId: String? = null,
    ) {
        val served = AtomicBoolean(false)
        server.createContext("/2018-06-01/runtime/invocation/next") { exchange ->
            if (served.compareAndSet(false, true)) {
                exchange.responseHeaders.add("Lambda-Runtime-Aws-Request-Id", requestId)
                traceId?.let { exchange.responseHeaders.add("Lambda-Runtime-Trace-Id", it) }
                val bytes = event.toByteArray()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } else {
                exchange.sendResponseHeaders(500, -1)
                exchange.close()
            }
        }
    }

    /** Answers [path], relative to [baseUrl], with [status]; the result completes with the first request to it. */
    fun capture(
        path: String,
        status: Int = 202,
    ): CompletableFuture<Request> {
        val request = CompletableFuture<Request>()
        server.createContext("/2018-06-01/runtime/$path") { exchange ->
            request.complete(Request(exchange.requestBody.readAllBytes().decodeToString(), exchange.requestHeaders))
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
        }
        return request
    }

    override fun close() = server.stop(0)
}

internal fun <T> CompletableFuture<T>.awaitBlocking(): T = get(10, TimeUnit.SECONDS)
