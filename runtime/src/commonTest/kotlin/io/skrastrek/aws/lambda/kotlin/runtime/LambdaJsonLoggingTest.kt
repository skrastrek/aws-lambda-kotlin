package io.skrastrek.aws.lambda.kotlin.runtime

import io.github.oshai.kotlinlogging.KLoggingEvent
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import io.skrastrek.aws.lambda.kotlin.core.withLambdaLogContext
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class LambdaJsonLoggingTest {
    private val appender = KotlinLoggingConfiguration.direct.appender
    private val level = KotlinLoggingConfiguration.direct.logLevel

    @AfterTest
    fun restore() {
        KotlinLoggingConfiguration.direct.appender = appender
        KotlinLoggingConfiguration.direct.logLevel = level
    }

    @Test
    fun `an event carries the log context and its payload`() {
        val event =
            KLoggingEvent(Level.INFO, null, "app", "hello", payload = mapOf("executionArn" to "arn:1", "attempt" to 2))

        val line = withLambdaLogContext("requestId" to "req-1") { lambdaJsonLine(event, 0) }

        assertEquals("req-1", line.getValue("requestId").jsonPrimitive.content)
        assertEquals("arn:1", line.getValue("executionArn").jsonPrimitive.content)
        assertEquals("2", line.getValue("attempt").jsonPrimitive.content)
    }

    @Test
    fun `an event's cause is rendered by its qualified type`() {
        val event = KLoggingEvent(Level.ERROR, null, "app", "failed", cause = IllegalStateException("boom"))

        val error = lambdaJsonLine(event, 0).getValue("error").jsonObject

        assertEquals(IllegalStateException::class.qualifiedName, error.getValue("type").jsonPrimitive.content)
    }

    @Test
    fun `Lambda's level names map to kotlin-logging's and anything else is INFO`() {
        assertEquals(Level.DEBUG, lambdaLogLevel("debug"))
        assertEquals(Level.ERROR, lambdaLogLevel("FATAL"))
        assertEquals(Level.INFO, lambdaLogLevel(null))
        assertEquals(Level.INFO, lambdaLogLevel("verbose"))
    }

    @Test
    fun `installLambdaJsonLogging points kotlin-logging at the JSON appender`() {
        installLambdaJsonLogging()

        assertSame(LambdaJsonAppender, KotlinLoggingConfiguration.direct.appender)
    }
}
