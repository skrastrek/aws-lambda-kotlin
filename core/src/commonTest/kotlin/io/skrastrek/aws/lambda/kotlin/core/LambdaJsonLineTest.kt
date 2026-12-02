package io.skrastrek.aws.lambda.kotlin.core

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class LambdaJsonLineTest {
    @Test
    fun `timestamps are RFC 3339 in UTC to the millisecond`() {
        assertEquals("1970-01-01T00:00:00.000Z", rfc3339Millis(0))
        assertEquals("1969-12-31T23:59:59.999Z", rfc3339Millis(-1))
        assertEquals("2000-02-29T12:34:56.007Z", rfc3339Millis(951_827_696_007))
        assertEquals("2024-12-31T23:59:59.000Z", rfc3339Millis(1_735_689_599_000))
        assertEquals("2100-03-01T00:00:00.000Z", rfc3339Millis(4_107_542_400_000))
    }

    @Test
    fun `context becomes top-level keys and never replaces the envelope`() {
        val line =
            lambdaJsonLine(
                epochMillis = 0,
                level = "WARN",
                message = "hello",
                logger = "app",
                context = mapOf("requestId" to "req-1", "level" to "TRACE", "absent" to null),
            )

        assertEquals(
            mapOf(
                "timestamp" to "1970-01-01T00:00:00.000Z",
                "level" to "WARN",
                "message" to "hello",
                "logger" to "app",
                "requestId" to "req-1",
            ),
            line.mapValues { it.value.jsonPrimitive.content },
        )
    }

    @Test
    fun `an error keeps its stack trace as one string`() {
        val line =
            lambdaJsonLine(
                0,
                "ERROR",
                "failed",
                "app",
                emptyMap(),
                error = LoggedError("kotlin.IllegalStateException", "boom", "trace\nlines"),
            )

        val error = line.getValue("error").jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(mapOf("type" to "kotlin.IllegalStateException", "message" to "boom", "stack_trace" to "trace\nlines"), error)
    }
}
