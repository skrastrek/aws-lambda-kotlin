package io.skrastrek.aws.lambda.kotlin.runtime

import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.coroutines.InitializingHandler
import io.skrastrek.aws.lambda.kotlin.coroutines.SuspendingRequestStreamHandler
import kotlinx.coroutines.delay
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InitErrorTest {
    private val api = FakeRuntimeApi()
    private val initError = api.capture("init/error")

    @AfterTest
    fun tearDown() = api.close()

    @Test
    fun `a failing init is reported to the init error endpoint and rethrown`() {
        val thrown =
            assertFailsWith<IllegalStateException> {
                LambdaNativeRuntime.init(api.baseUrl) { error("MISSING_TABLE is not set") }
            }

        assertEquals("MISSING_TABLE is not set", thrown.message)
        val posted = initError.awaitBlocking()
        assertEquals("Unhandled", posted.headers.getFirst("Lambda-Runtime-Function-Error-Type"))
        assertTrue(""""errorMessage":"MISSING_TABLE is not set"""" in posted.body, posted.body)
        assertTrue(""""errorType":"java.lang.IllegalStateException"""" in posted.body, posted.body)
        assertTrue(""""stackTrace":[""" in posted.body, posted.body)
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

        LambdaNativeRuntime.init(api.baseUrl) { LambdaNativeRuntime.BufferedResponse(handler, api.baseUrl) }

        assertFalse(initError.isDone)
    }

    private class Initializing(
        private val initialize: suspend () -> Unit,
    ) : SuspendingRequestStreamHandler,
        InitializingHandler {
        override suspend fun initialize() = initialize.invoke()

        override suspend fun handle(
            input: Source,
            output: Sink,
            context: Context,
        ) = Unit
    }

    @Test
    fun `init runs the handler's initialize before returning`() {
        var initialized = false
        val handler =
            Initializing {
                delay(1)
                initialized = true
            }

        LambdaNativeRuntime.init(api.baseUrl) { LambdaNativeRuntime.BufferedResponse(handler, api.baseUrl) }

        assertTrue(initialized)
        assertFalse(initError.isDone)
    }

    @Test
    fun `a failing initialize is reported to the init error endpoint and rethrown`() {
        val handler = Initializing { error("Secret not found") }

        val thrown =
            assertFailsWith<IllegalStateException> {
                LambdaNativeRuntime.init(api.baseUrl) { LambdaNativeRuntime.StreamResponse(handler, api.baseUrl) }
            }

        assertEquals("Secret not found", thrown.message)
        assertTrue(""""errorMessage":"Secret not found"""" in initError.awaitBlocking().body)
    }
}
