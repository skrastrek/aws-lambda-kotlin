package io.skrastrek.aws.lambda.kotlin.runtime

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThrowableAndTraceTest {
    private lateinit var server: HttpServer
    private val scope = CoroutineScope(Dispatchers.IO)

    @BeforeTest
    fun setUp() {
        server = HttpServer.create(InetSocketAddress(0), 0)
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
        scope.cancel()
    }

    private fun base() = "http://localhost:${server.address.port}/2018-06-01/runtime"

    /** Serves one invocation, then fails /next so the runtime loop ends. */
    private fun serveOnce(
        requestId: String,
        traceId: String? = null,
    ) {
        val served = AtomicBoolean(false)
        server.createContext("/2018-06-01/runtime/invocation/next") { exchange ->
            if (served.compareAndSet(false, true)) {
                exchange.responseHeaders.add("Lambda-Runtime-Aws-Request-Id", requestId)
                traceId?.let { exchange.responseHeaders.add("Lambda-Runtime-Trace-Id", it) }
                val body = "{}".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            } else {
                exchange.sendResponseHeaders(500, -1)
                exchange.close()
            }
        }
    }

    private fun capture(path: String): CompletableFuture<String> {
        val body = CompletableFuture<String>()
        server.createContext(path) { exchange ->
            body.complete(exchange.requestBody.readAllBytes().decodeToString())
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        return body
    }

    private fun start(runtime: LambdaNativeRuntime) {
        scope.launch { runCatching { runtime.start() } }
    }

    @Test
    fun `a handler's Error is reported like an exception`() {
        serveOnce("req-error")
        val error = capture("/2018-06-01/runtime/invocation/req-error/error")

        start(LambdaNativeRuntime.BufferedResponse({ _, _, _ -> TODO("not built yet") }, base(), { _, _ -> }))

        val body = error.get(10, TimeUnit.SECONDS)
        assertTrue("\"errorType\":\"kotlin.NotImplementedError\"" in body, body)
        assertTrue("not built yet" in body, body)
    }

    @Test
    fun `the invocation's trace header is set for tracing SDKs`() {
        val traceHeader = "Root=1-5759e988-bd862e3fe1be46a994272793;Parent=53995c3f42cd8ad8;Sampled=1"
        serveOnce("req-trace", traceHeader)
        capture("/2018-06-01/runtime/invocation/req-trace/response")
        val seen = CompletableFuture<String?>()

        start(
            LambdaNativeRuntime.BufferedResponse(
                { _, _, _ -> seen.complete(System.getProperty("com.amazonaws.xray.traceHeader")) },
                base(),
            ),
        )

        assertEquals(traceHeader, seen.get(10, TimeUnit.SECONDS))
    }
}
