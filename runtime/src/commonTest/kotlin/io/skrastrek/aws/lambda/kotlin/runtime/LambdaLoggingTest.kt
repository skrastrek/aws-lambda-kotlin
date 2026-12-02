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

class LambdaLoggingTest {
    private val appender = KotlinLoggingConfiguration.direct.appender
    private val level = KotlinLoggingConfiguration.direct.logLevel

    @AfterTest
    fun restore() {
        KotlinLoggingConfiguration.direct.appender = appender
        KotlinLoggingConfiguration.direct.logLevel = level
    }

    private val event =
        KLoggingEvent(Level.INFO, null, "app", "hello", payload = mapOf("executionArn" to "arn:1", "attempt" to 2))

    @Test
    fun `a JSON line carries the log context and the event's payload`() {
        val line = withLambdaLogContext("requestId" to "req-1") { lambdaJsonLine(event, 0) }

        assertEquals("req-1", line.getValue("requestId").jsonPrimitive.content)
        assertEquals("arn:1", line.getValue("executionArn").jsonPrimitive.content)
        assertEquals("2", line.getValue("attempt").jsonPrimitive.content)
    }

    @Test
    fun `a JSON line renders a cause by its qualified type`() {
        val failed = KLoggingEvent(Level.ERROR, null, "app", "failed", cause = IllegalStateException("boom"))

        val error = lambdaJsonLine(failed, 0).getValue("error").jsonObject

        assertEquals(IllegalStateException::class.qualifiedName, error.getValue("type").jsonPrimitive.content)
    }

    @Test
    fun `a text line is Lambda's layout with the other fields after the message`() {
        val line = withLambdaLogContext("requestId" to "req-1") { lambdaTextLine(event, 123) }

        assertEquals("1970-01-01T00:00:00.123Z\treq-1\tINFO\thello executionArn=arn:1 attempt=2", line)
    }

    @Test
    fun `a text line keeps a stack trace in one log event`() {
        val failed = KLoggingEvent(Level.ERROR, null, "app", "failed", cause = IllegalStateException("boom"))

        val line = lambdaTextLine(failed, 0)

        assertEquals(false, '\n' in line, line)
        assertEquals(true, line.startsWith("1970-01-01T00:00:00Z\t\tERROR\tfailed\r"), line)
    }

    @Test
    fun `Lambda's level names map to kotlin-logging's and anything else is INFO`() {
        assertEquals(Level.DEBUG, lambdaLogLevel("debug"))
        assertEquals(Level.ERROR, lambdaLogLevel("FATAL"))
        assertEquals(Level.INFO, lambdaLogLevel(null))
        assertEquals(Level.INFO, lambdaLogLevel("verbose"))
    }

    @Test
    fun `LambdaLogging Json and Text install their appenders`() {
        LambdaLogging.Json.install()
        assertSame(LambdaJsonAppender, KotlinLoggingConfiguration.direct.appender)

        LambdaLogging.Text.install()
        assertSame(LambdaTextAppender, KotlinLoggingConfiguration.direct.appender)
    }
}
