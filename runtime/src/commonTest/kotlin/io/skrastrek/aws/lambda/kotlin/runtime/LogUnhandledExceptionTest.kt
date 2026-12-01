package io.skrastrek.aws.lambda.kotlin.runtime

import io.github.oshai.kotlinlogging.Appender
import io.github.oshai.kotlinlogging.DirectLoggerFactory
import io.github.oshai.kotlinlogging.KLoggingEvent
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.core.EmptyContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LogUnhandledExceptionTest {
    private val events = mutableListOf<KLoggingEvent>()
    private val factory = KotlinLoggingConfiguration.loggerFactory
    private val appender = KotlinLoggingConfiguration.direct.appender

    @BeforeTest
    fun capture() {
        KotlinLoggingConfiguration.loggerFactory = DirectLoggerFactory
        KotlinLoggingConfiguration.direct.appender =
            object : Appender {
                override fun log(loggingEvent: KLoggingEvent) {
                    events += loggingEvent
                }
            }
    }

    @AfterTest
    fun restore() {
        KotlinLoggingConfiguration.loggerFactory = factory
        KotlinLoggingConfiguration.direct.appender = appender
    }

    private object Invocation : Context by EmptyContext {
        override val awsRequestId = "req-1"
    }

    @Test
    fun logsTheExceptionAtErrorWithTheRequestId() {
        val boom = IllegalStateException("boom")

        logUnhandledException(boom, Invocation)

        val event = events.single()
        assertEquals(RUNTIME_LOGGER_NAME, event.loggerName)
        assertEquals(Level.ERROR, event.level)
        assertEquals(boom, event.cause)
        assertEquals(mapOf<String, Any?>("requestId" to "req-1"), event.payload)
    }
}
