package io.skrastrek.aws.lambda.kotlin.runtime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.CompletableFuture
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThrowableAndTraceTest {
    private val api = FakeRuntimeApi()
    private val scope = CoroutineScope(Dispatchers.IO)

    @AfterTest
    fun tearDown() {
        api.close()
        scope.cancel()
    }

    private fun start(runtime: LambdaNativeRuntime) {
        scope.launch { runCatching { runtime.start() } }
    }

    @Test
    fun `a handler's Error is reported like an exception`() {
        api.serveOnce("req-error")
        val error = api.capture("invocation/req-error/error")

        start(LambdaNativeRuntime.BufferedResponse({ _, _, _ -> TODO("not built yet") }, api.baseUrl, { _, _ -> }))

        val body = error.awaitBlocking().body
        assertTrue("\"errorType\":\"kotlin.NotImplementedError\"" in body, body)
        assertTrue("not built yet" in body, body)
    }

    @Test
    fun `the invocation's trace header is set for tracing SDKs`() {
        val traceHeader = "Root=1-5759e988-bd862e3fe1be46a994272793;Parent=53995c3f42cd8ad8;Sampled=1"
        api.serveOnce("req-trace", traceId = traceHeader)
        api.capture("invocation/req-trace/response")
        val seen = CompletableFuture<String?>()

        start(
            LambdaNativeRuntime.BufferedResponse(
                { _, _, _ -> seen.complete(System.getProperty("com.amazonaws.xray.traceHeader")) },
                api.baseUrl,
            ),
        )

        assertEquals(traceHeader, seen.awaitBlocking())
    }
}
