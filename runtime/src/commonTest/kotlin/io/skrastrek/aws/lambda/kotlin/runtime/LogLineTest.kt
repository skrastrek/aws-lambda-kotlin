package io.skrastrek.aws.lambda.kotlin.runtime

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogLineTest {
    @Test
    fun aMultiLineMessageIsOneJsonLine() {
        val line = logLine("INFO", "first\nsecond", "req-1")

        assertEquals(1, line.lines().size)
        val json = Json.parseToJsonElement(line).jsonObject
        assertEquals(setOf("timestamp", "level", "message", "requestId"), json.keys)
        assertEquals("INFO", json.getValue("level").jsonPrimitive.content)
        assertEquals("first\nsecond", json.getValue("message").jsonPrimitive.content)
        assertEquals("req-1", json.getValue("requestId").jsonPrimitive.content)
    }

    @Test
    fun anExceptionIsWrittenInTheRuntimeApisErrorShape() {
        val line = logLine("ERROR", "Unhandled exception in Lambda handler", "req-1", IllegalStateException("boom"))

        assertEquals(1, line.lines().size)
        val json = Json.parseToJsonElement(line).jsonObject
        assertEquals("ERROR", json.getValue("level").jsonPrimitive.content)
        assertEquals("boom", json.getValue("errorMessage").jsonPrimitive.content)
        assertTrue(json.getValue("errorType").jsonPrimitive.content.endsWith("IllegalStateException"))
        assertTrue(json.getValue("stackTrace").jsonArray.isNotEmpty())
    }
}
