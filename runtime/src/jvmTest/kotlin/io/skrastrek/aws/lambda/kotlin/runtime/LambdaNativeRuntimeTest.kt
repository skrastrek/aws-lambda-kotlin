package io.skrastrek.aws.lambda.kotlin.runtime

import com.sun.net.httpserver.HttpServer
import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.coroutines.SuspendingRequestStreamHandler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.Sink
import kotlinx.io.Source
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LambdaNativeRuntimeTest {
    private lateinit var server: HttpServer
    private lateinit var runtimeScope: CoroutineScope
    private var port: Int = 0

    @BeforeTest
    fun setUp() {
        runtimeScope = CoroutineScope(Dispatchers.IO)
        server = HttpServer.create(InetSocketAddress(0), 0)
        server.start()
        port = server.address.port
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
        runtimeScope.cancel()
    }

    private fun base() = "http://localhost:$port/2018-06-01/runtime"

    private fun registerNextInvocation(
        requestId: String,
        eventBody: String,
    ) {
        val gate = Channel<Unit>(capacity = 1).apply { trySend(Unit) }
        server.createContext("/2018-06-01/runtime/invocation/next") { exchange ->
            if (gate.tryReceive().isSuccess) {
                exchange.responseHeaders.add("Lambda-Runtime-Aws-Request-Id", requestId)
                val bytes = eventBody.toByteArray()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } else {
                // Missing request-id header makes next() throw in start(), stopping the loop
                exchange.sendResponseHeaders(500, -1)
                exchange.close()
            }
        }
    }

    private fun startRuntime(runtime: LambdaNativeRuntime) {
        runtimeScope.launch {
            try {
                runtime.start()
            } catch (_: Exception) {
            }
        }
    }

    @Test
    fun `BufferedResponse passes event body to handler and posts output to response endpoint`() =
        runTest {
            val requestId = "req-buffered-01"
            val eventBody = """{"action":"test"}"""
            val capturedBody = CompletableDeferred<String>()
            val capturedContentType = CompletableDeferred<String>()

            registerNextInvocation(requestId, eventBody)
            server.createContext("/2018-06-01/runtime/invocation/$requestId/response") { exchange ->
                capturedBody.complete(exchange.requestBody.readBytes().decodeToString())
                capturedContentType.complete(exchange.requestHeaders.getFirst("Content-Type"))
                exchange.sendResponseHeaders(202, -1)
                exchange.close()
            }

            startRuntime(
                LambdaNativeRuntime.BufferedResponse(
                    { input, output, _ -> input.transferTo(output) },
                    base(),
                ),
            )

            assertEquals(eventBody, capturedBody.await())
            assertEquals("application/json", capturedContentType.await())
        }

    @Test
    fun `BufferedResponse posts to error endpoint on handler exception`() =
        runTest {
            val requestId = "req-buffered-02"
            val capturedErrorBody = CompletableDeferred<String>()
            val capturedErrorType = CompletableDeferred<String>()

            registerNextInvocation(requestId, "{}")
            server.createContext("/2018-06-01/runtime/invocation/$requestId/error") { exchange ->
                capturedErrorBody.complete(exchange.requestBody.readBytes().decodeToString())
                capturedErrorType.complete(exchange.requestHeaders.getFirst("Lambda-Runtime-Function-Error-Type"))
                exchange.sendResponseHeaders(202, -1)
                exchange.close()
            }

            startRuntime(
                LambdaNativeRuntime.BufferedResponse(
                    { _, _, _ -> throw RuntimeException("handler error") },
                    base(),
                ),
            )

            val body = capturedErrorBody.await()
            assertTrue(""""errorMessage":"handler error"""" in body)
            assertTrue(""""errorType":"java.lang.RuntimeException"""" in body)
            assertTrue(""""stackTrace":[""" in body, body)
            assertEquals("Unhandled", capturedErrorType.await())
        }

    @Test
    fun `onUnhandledException receives the exception and context before the error is reported`() =
        runTest {
            val requestId = "req-buffered-03"
            val captured = CompletableDeferred<Pair<String?, String>>()
            val errorReported = CompletableDeferred<Unit>()

            registerNextInvocation(requestId, "{}")
            server.createContext("/2018-06-01/runtime/invocation/$requestId/error") { exchange ->
                exchange.requestBody.readBytes()
                errorReported.complete(Unit)
                exchange.sendResponseHeaders(202, -1)
                exchange.close()
            }

            startRuntime(
                LambdaNativeRuntime.BufferedResponse(
                    { _, _, _ -> throw RuntimeException("handler error") },
                    base(),
                ) { e, context -> captured.complete(e.message to context.awsRequestId) },
            )

            assertEquals("handler error" to requestId, captured.await())
            errorReported.await()
        }

    @Test
    fun `StreamResponse passes event body to handler and posts output with streaming headers`() =
        runTest {
            val requestId = "req-stream-01"
            val eventBody = """{"action":"stream"}"""
            val capturedBody = CompletableDeferred<String>()
            val capturedResponseMode = CompletableDeferred<String>()
            val capturedContentType = CompletableDeferred<String>()

            registerNextInvocation(requestId, eventBody)
            server.createContext("/2018-06-01/runtime/invocation/$requestId/response") { exchange ->
                capturedBody.complete(exchange.requestBody.readBytes().decodeToString())
                capturedResponseMode.complete(exchange.requestHeaders.getFirst("Lambda-Runtime-Function-Response-Mode"))
                capturedContentType.complete(exchange.requestHeaders.getFirst("Content-Type"))
                exchange.sendResponseHeaders(202, -1)
                exchange.close()
            }

            startRuntime(
                LambdaNativeRuntime.StreamResponse(
                    { input, output, _ -> input.transferTo(output) },
                    base(),
                ),
            )

            assertEquals(eventBody, capturedBody.await())
            assertEquals("streaming", capturedResponseMode.await())
            assertEquals("application/vnd.awslambda.http-integration-response", capturedContentType.await())
        }

    private fun respondTo(
        requestId: String,
        endpoint: String,
        status: Int,
        captured: CompletableDeferred<String> = CompletableDeferred(),
    ) = captured.also {
        server.createContext("/2018-06-01/runtime/invocation/$requestId/$endpoint") { exchange ->
            it.complete(exchange.requestBody.readBytes().decodeToString())
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
        }
    }

    @Test
    fun `StreamResponse never posts to the error endpoint once streaming has begun`() =
        runTest {
            val requestId = "req-stream-02"
            val unhandled = CompletableDeferred<String?>()
            registerNextInvocation(requestId, "{}")
            respondTo(requestId, "response", 202)
            val error = respondTo(requestId, "error", 202)

            // The second /next answers 500, which ends the runtime: everything before it has run.
            assertFailsWith<RuntimeApiException> {
                LambdaNativeRuntime
                    .StreamResponse({ _, _, _ -> throw RuntimeException("stream error") }, base()) { e, _ ->
                        unhandled.complete(e.message)
                    }.start()
            }

            assertEquals("stream error", unhandled.await())
            assertFalse(error.isCompleted)
        }

    @Test
    fun `a rejected response is reported to the error endpoint`() =
        runTest {
            val requestId = "req-rejected-01"
            registerNextInvocation(requestId, "{}")
            respondTo(requestId, "response", 413)
            val error = respondTo(requestId, "error", 202)

            val stopped =
                assertFailsWith<RuntimeApiException> {
                    LambdaNativeRuntime.BufferedResponse({ input, output, _ -> input.transferTo(output) }, base()).start()
                }

            val body = error.await()
            assertTrue(""""errorType":"io.skrastrek.aws.lambda.kotlin.runtime.RuntimeApiException"""" in body, body)
            assertTrue("413" in body, body)
            assertEquals("invocation/next" to 500, stopped.endpoint to stopped.statusCode)
        }

    @Test
    fun `a container error ends the runtime without reporting`() =
        runTest {
            val requestId = "req-container-01"
            registerNextInvocation(requestId, "{}")
            respondTo(requestId, "response", 500)
            val error = respondTo(requestId, "error", 202)

            val stopped =
                assertFailsWith<RuntimeApiException> {
                    LambdaNativeRuntime.BufferedResponse({ input, output, _ -> input.transferTo(output) }, base()).start()
                }

            assertEquals("invocation/$requestId/response" to 500, stopped.endpoint to stopped.statusCode)
            assertFalse(error.isCompleted)
        }

    @Test
    fun `BufferedResponse invokes a suspending handler and posts its output`() =
        runTest {
            val requestId = "req-suspending-01"
            val eventBody = """{"action":"suspend"}"""
            val capturedBody = CompletableDeferred<String>()

            registerNextInvocation(requestId, eventBody)
            server.createContext("/2018-06-01/runtime/invocation/$requestId/response") { exchange ->
                capturedBody.complete(exchange.requestBody.readBytes().decodeToString())
                exchange.sendResponseHeaders(202, -1)
                exchange.close()
            }

            startRuntime(
                LambdaNativeRuntime.BufferedResponse(
                    object : SuspendingRequestStreamHandler {
                        override suspend fun handle(
                            input: Source,
                            output: Sink,
                            context: Context,
                        ) {
                            delay(10)
                            input.transferTo(output)
                        }
                    },
                    base(),
                ),
            )

            assertEquals(eventBody, capturedBody.await())
        }

    @Test
    fun `BufferedResponse posts to error endpoint when a suspending handler throws`() =
        runTest {
            val requestId = "req-suspending-02"
            val capturedErrorBody = CompletableDeferred<String>()
            val capturedErrorType = CompletableDeferred<String>()

            registerNextInvocation(requestId, "{}")
            server.createContext("/2018-06-01/runtime/invocation/$requestId/error") { exchange ->
                capturedErrorBody.complete(exchange.requestBody.readBytes().decodeToString())
                capturedErrorType.complete(exchange.requestHeaders.getFirst("Lambda-Runtime-Function-Error-Type"))
                exchange.sendResponseHeaders(202, -1)
                exchange.close()
            }

            startRuntime(
                LambdaNativeRuntime.BufferedResponse(
                    object : SuspendingRequestStreamHandler {
                        override suspend fun handle(
                            input: Source,
                            output: Sink,
                            context: Context,
                        ) {
                            delay(10)
                            throw RuntimeException("suspending handler error")
                        }
                    },
                    base(),
                ),
            )

            val body = capturedErrorBody.await()
            assertTrue(""""errorMessage":"suspending handler error"""" in body)
            assertTrue(""""errorType":"java.lang.RuntimeException"""" in body)
            assertEquals("Unhandled", capturedErrorType.await())
        }
}
