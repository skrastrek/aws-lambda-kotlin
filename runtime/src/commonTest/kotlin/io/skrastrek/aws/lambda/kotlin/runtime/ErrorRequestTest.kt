package io.skrastrek.aws.lambda.kotlin.runtime

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ErrorRequestTest {
    @Test
    fun encodesTheRuntimeApisErrorBody() {
        val body = Json.encodeToString(ErrorRequest.serializer(), ErrorRequest.of(IllegalStateException("boom")))

        val json = Json.parseToJsonElement(body).jsonObject
        assertEquals(setOf("errorMessage", "errorType", "stackTrace"), json.keys)
        assertEquals("boom", json.getValue("errorMessage").jsonPrimitive.content)
        assertTrue(json.getValue("errorType").jsonPrimitive.content.endsWith("IllegalStateException"))
        assertTrue(json.getValue("stackTrace").jsonArray.isNotEmpty())
    }

    @Test
    fun anExceptionWithoutAMessageReportsUnknownError() {
        assertEquals("Unknown error", ErrorRequest.of(RuntimeException()).errorMessage)
    }
}
