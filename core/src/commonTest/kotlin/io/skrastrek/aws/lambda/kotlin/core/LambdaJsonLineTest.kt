package io.skrastrek.aws.lambda.kotlin.core

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class LambdaJsonLineTest {
    @Test
    fun `context becomes top-level keys and never replaces the envelope`() {
        val line =
            lambdaJsonLine(
                epochMillis = 1_764_663_330_123,
                level = "WARN",
                message = "hello",
                logger = "app",
                context = mapOf("requestId" to "req-1", "level" to "TRACE", "absent" to null),
            )

        assertEquals(
            mapOf(
                "timestamp" to "2025-12-02T08:15:30.123Z",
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
