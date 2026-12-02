package io.skrastrek.aws.lambda.kotlin.coroutines

import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.core.LambdaLogContext
import io.skrastrek.aws.lambda.kotlin.core.withLambdaLogContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.io.writeString
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.amazonaws.services.lambda.runtime.Context as AwsContext

class LambdaLogContextJvmTest {
    @Test
    fun `asContextElement carries the fields to the thread a coroutine resumes on`() {
        val seen =
            withLambdaLogContext("tenant" to "t-1") {
                runBlocking { withContext(Dispatchers.IO + LambdaLogContext.asContextElement()) { LambdaLogContext.current() } }
            }

        assertEquals(mapOf("tenant" to "t-1"), seen)
        assertTrue(LambdaLogContext.current().isEmpty())
    }

    @Test
    fun `the managed runtime bridge logs with the invocation's requestId on any dispatcher`() {
        val handler =
            object : SuspendingRequestStreamHandler {
                override suspend fun handle(
                    input: Source,
                    output: Sink,
                    context: Context,
                ) = withContext(Dispatchers.Default) { output.writeString(LambdaLogContext.current()["requestId"].orEmpty()) }
            }
        val output = ByteArrayOutputStream()

        handler.handleRequest(ByteArrayInputStream(ByteArray(0)), output, invocation("req-1"))

        assertEquals("req-1", output.toString(Charsets.UTF_8))
        assertTrue(LambdaLogContext.current().isEmpty())
    }
}

private fun invocation(requestId: String) =
    Proxy.newProxyInstance(AwsContext::class.java.classLoader, arrayOf(AwsContext::class.java)) { _, method, _ ->
        if (method.name == "getAwsRequestId") requestId else null
    } as AwsContext
