package io.skrastrek.aws.lambda.kotlin.core

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class LambdaLogLineTest {
    private val line =
        LambdaLogLine(
            timestamp = Instant.fromEpochMilliseconds(1_764_663_330_123),
            level = "WARN",
            message = "hello",
            logger = "app",
            fields = mapOf("requestId" to "req-1"),
        )

    @Test
    fun `encodes the envelope then the fields as top-level keys`() {
        assertEquals(
            """{"timestamp":"2025-12-02T08:15:30.123Z","level":"WARN","message":"hello","logger":"app","requestId":"req-1"}""",
            line.encode(),
        )
    }

    @Test
    fun `a field named like an envelope key never replaces it`() {
        val encoded = line.copy(fields = mapOf("level" to "TRACE", "timestamp" to "never")).encode()

        assertEquals(line.copy(fields = emptyMap()), Json.decodeFromString<LambdaLogLine>(encoded))
    }

    @Test
    fun `an error keeps its stack trace as one string`() {
        val failed = line.copy(fields = emptyMap(), error = LoggedError("kotlin.IllegalStateException", "boom", "trace\nlines"))

        assertEquals(
            """{"timestamp":"2025-12-02T08:15:30.123Z","level":"WARN","message":"hello","logger":"app",""" +
                """"error":{"type":"kotlin.IllegalStateException","message":"boom","stack_trace":"trace\nlines"}}""",
            failed.encode(),
        )
    }

    @Test
    fun `decodes what it encodes`() {
        val full = line.copy(thread = "main", error = LoggedError("E", null, "trace"))

        assertEquals(full, Json.decodeFromString<LambdaLogLine>(full.encode()))
    }
}
