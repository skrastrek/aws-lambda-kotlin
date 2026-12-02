package io.skrastrek.aws.lambda.kotlin.runtime

import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.coroutines.SuspendingRequestStreamHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.io.Sink
import kotlinx.io.Source
import java.util.concurrent.CompletableFuture
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LambdaNativeRuntimeTest {
    private val api = FakeRuntimeApi()
    private val runtimeScope = CoroutineScope(Dispatchers.IO)

    @AfterTest
    fun tearDown() {
        api.close()
        runtimeScope.cancel()
    }

    private fun startRuntime(runtime: LambdaNativeRuntime) {
        runtimeScope.launch { runCatching { runtime.start() } }
    }

    private fun suspendingHandler(body: (Source, Sink) -> Unit) =
        object : SuspendingRequestStreamHandler {
            override suspend fun handle(
                input: Source,
                output: Sink,
                context: Context,
            ) {
                delay(10)
                body(input, output)
            }
        }

    @Test
    fun `BufferedResponse passes event body to handler and posts output to response endpoint`() {
        val eventBody = """{"action":"test"}"""
        api.serveOnce("req-buffered-01", eventBody)
        val response = api.capture("invocation/req-buffered-01/response")

        startRuntime(LambdaNativeRuntime.BufferedResponse({ input, output, _ -> input.transferTo(output) }, api.baseUrl))

        val request = response.awaitBlocking()
        assertEquals(eventBody, request.body)
        assertEquals("application/json", request.headers.getFirst("Content-Type"))
    }

    @Test
    fun `BufferedResponse posts to error endpoint on handler exception`() {
        api.serveOnce("req-buffered-02")
        val error = api.capture("invocation/req-buffered-02/error")

        startRuntime(LambdaNativeRuntime.BufferedResponse({ _, _, _ -> throw RuntimeException("handler error") }, api.baseUrl))

        val request = error.awaitBlocking()
        assertTrue(""""errorMessage":"handler error"""" in request.body)
        assertTrue(""""errorType":"java.lang.RuntimeException"""" in request.body)
        assertTrue(""""stackTrace":[""" in request.body, request.body)
        assertEquals("Unhandled", request.headers.getFirst("Lambda-Runtime-Function-Error-Type"))
    }

    @Test
    fun `onUnhandledException receives the exception and context before the error is reported`() {
        val requestId = "req-buffered-03"
        val captured = CompletableFuture<Pair<String?, String>>()
        api.serveOnce(requestId)
        val error = api.capture("invocation/$requestId/error")

        startRuntime(
            LambdaNativeRuntime.BufferedResponse(
                { _, _, _ -> throw RuntimeException("handler error") },
                api.baseUrl,
            ) { e, context -> captured.complete(e.message to context.awsRequestId) },
        )

        assertEquals("handler error" to requestId, captured.awaitBlocking())
        error.awaitBlocking()
    }

    @Test
    fun `StreamResponse passes event body to handler and posts output with streaming headers`() {
        val eventBody = """{"action":"stream"}"""
        api.serveOnce("req-stream-01", eventBody)
        val response = api.capture("invocation/req-stream-01/response")

        startRuntime(LambdaNativeRuntime.StreamResponse({ input, output, _ -> input.transferTo(output) }, api.baseUrl))

        val request = response.awaitBlocking()
        assertEquals(eventBody, request.body)
        assertEquals("streaming", request.headers.getFirst("Lambda-Runtime-Function-Response-Mode"))
        assertEquals("application/vnd.awslambda.http-integration-response", request.headers.getFirst("Content-Type"))
    }

    @Test
    fun `StreamResponse never posts to the error endpoint once streaming has begun`() {
        val requestId = "req-stream-02"
        val unhandled = CompletableFuture<String?>()
        api.serveOnce(requestId)
        api.capture("invocation/$requestId/response")
        val error = api.capture("invocation/$requestId/error")

        // The second /next answers 500, which ends the runtime: everything before it has run.
        assertFailsWith<RuntimeApiException> {
            LambdaNativeRuntime
                .StreamResponse({ _, _, _ -> throw RuntimeException("stream error") }, api.baseUrl) { e, _ ->
                    unhandled.complete(e.message)
                }.start()
        }

        assertEquals("stream error", unhandled.awaitBlocking())
        assertFalse(error.isDone)
    }

    @Test
    fun `a rejected response is reported to the error endpoint`() {
        val requestId = "req-rejected-01"
        api.serveOnce(requestId)
        api.capture("invocation/$requestId/response", status = 413)
        val error = api.capture("invocation/$requestId/error")

        val stopped =
            assertFailsWith<RuntimeApiException> {
                LambdaNativeRuntime.BufferedResponse({ input, output, _ -> input.transferTo(output) }, api.baseUrl).start()
            }

        val body = error.awaitBlocking().body
        assertTrue(""""errorType":"io.skrastrek.aws.lambda.kotlin.runtime.RuntimeApiException"""" in body, body)
        assertTrue("413" in body, body)
        assertEquals("invocation/next" to 500, stopped.endpoint to stopped.statusCode)
    }

    @Test
    fun `a container error ends the runtime without reporting`() {
        val requestId = "req-container-01"
        api.serveOnce(requestId)
        api.capture("invocation/$requestId/response", status = 500)
        val error = api.capture("invocation/$requestId/error")

        val stopped =
            assertFailsWith<RuntimeApiException> {
                LambdaNativeRuntime.BufferedResponse({ input, output, _ -> input.transferTo(output) }, api.baseUrl).start()
            }

        assertEquals("invocation/$requestId/response" to 500, stopped.endpoint to stopped.statusCode)
        assertFalse(error.isDone)
    }

    @Test
    fun `BufferedResponse invokes a suspending handler and posts its output`() {
        val eventBody = """{"action":"suspend"}"""
        api.serveOnce("req-suspending-01", eventBody)
        val response = api.capture("invocation/req-suspending-01/response")

        startRuntime(LambdaNativeRuntime.BufferedResponse(suspendingHandler { input, output -> input.transferTo(output) }, api.baseUrl))

        assertEquals(eventBody, response.awaitBlocking().body)
    }

    @Test
    fun `BufferedResponse posts to error endpoint when a suspending handler throws`() {
        api.serveOnce("req-suspending-02")
        val error = api.capture("invocation/req-suspending-02/error")

        startRuntime(
            LambdaNativeRuntime.BufferedResponse(
                suspendingHandler { _, _ -> throw RuntimeException("suspending handler error") },
                api.baseUrl,
            ),
        )

        val request = error.awaitBlocking()
        assertTrue(""""errorMessage":"suspending handler error"""" in request.body)
        assertTrue(""""errorType":"java.lang.RuntimeException"""" in request.body)
        assertEquals("Unhandled", request.headers.getFirst("Lambda-Runtime-Function-Error-Type"))
    }
}
