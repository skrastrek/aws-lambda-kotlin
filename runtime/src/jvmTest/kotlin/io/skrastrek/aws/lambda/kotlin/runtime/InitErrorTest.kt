package io.skrastrek.aws.lambda.kotlin.runtime

import com.sun.net.httpserver.HttpServer
import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.coroutines.SuspendingRequestStreamHandler
import kotlinx.io.Sink
import kotlinx.io.Source
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InitErrorTest {
    private lateinit var server: HttpServer
    private val body = CompletableFuture<String>()
    private val errorType = CompletableFuture<String?>()

    @BeforeTest
    fun setUp() {
        server = HttpServer.create(InetSocketAddress(0), 0)
        server.createContext("/2018-06-01/runtime/init/error") { exchange ->
            errorType.complete(exchange.requestHeaders.getFirst("Lambda-Runtime-Function-Error-Type"))
            body.complete(exchange.requestBody.readAllBytes().decodeToString())
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        server.start()
    }

    @AfterTest
    fun tearDown() = server.stop(0)

    private fun base() = "http://localhost:${server.address.port}/2018-06-01/runtime"

    @Test
    fun `a failing init is reported to the init error endpoint and rethrown`() {
        val thrown =
            assertFailsWith<IllegalStateException> {
                LambdaNativeRuntime.init(base()) { error("MISSING_TABLE is not set") }
            }

        assertEquals("MISSING_TABLE is not set", thrown.message)
        assertEquals("Unhandled", errorType.get())
        val posted = body.get()
        assertTrue(""""errorMessage":"MISSING_TABLE is not set"""" in posted, posted)
        assertTrue(""""errorType":"java.lang.IllegalStateException"""" in posted, posted)
        assertTrue(""""stackTrace":[""" in posted, posted)
    }

    @Test
    fun `a successful init returns the runtime and reports nothing`() {
        val handler =
            object : SuspendingRequestStreamHandler {
                override suspend fun handle(
                    input: Source,
                    output: Sink,
                    context: Context,
                ) = Unit
            }

        val runtime = LambdaNativeRuntime.init(base()) { LambdaNativeRuntime.BufferedResponse(handler, base()) }

        assertTrue(runtime is LambdaNativeRuntime.BufferedResponse)
        assertFalse(body.isDone)
    }
}
