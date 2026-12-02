package io.skrastrek.aws.lambda.kotlin.coroutines

import io.skrastrek.aws.lambda.kotlin.core.LambdaLogContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import io.skrastrek.aws.lambda.kotlin.core.withLambdaLogContext as withFields

class WithLambdaLogContextTest {
    @Test
    fun `the fields survive every resumption on another thread`() {
        val seen =
            withFields("requestId" to "req-1") {
                runBlocking {
                    withLambdaLogContext(Dispatchers.Default, "orderId" to "o-1") {
                        repeat(20) {
                            yield()
                            delay(1)
                        }
                        LambdaLogContext.current()
                    }
                }
            }

        assertEquals(mapOf("requestId" to "req-1", "orderId" to "o-1"), seen)
    }

    @Test
    fun `coroutines started inside carry the fields`() {
        val seen =
            runBlocking {
                withLambdaLogContext(Dispatchers.Default, "orderId" to "o-1") {
                    (1..8)
                        .map {
                            async {
                                delay(1)
                                LambdaLogContext.current()["orderId"]
                            }
                        }.awaitAll()
                }
            }

        assertEquals(List(8) { "o-1" }, seen)
    }

    @Test
    fun `the caller's thread keeps its own fields`() {
        withFields("requestId" to "req-1") {
            runBlocking { withLambdaLogContext(Dispatchers.Default, "orderId" to "o-1") { yield() } }

            assertEquals(mapOf("requestId" to "req-1"), LambdaLogContext.current())
        }
        assertTrue(LambdaLogContext.current().isEmpty())
    }
}
