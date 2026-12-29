package io.skrastrek.aws.lambda.kotlin.ktor

import io.github.oshai.kotlinlogging.Appender
import io.github.oshai.kotlinlogging.KLoggingEvent
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import io.ktor.http.Headers
import io.ktor.server.application.log
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.util.logging.LogLevel
import io.skrastrek.aws.lambda.kotlin.core.EmptyContext
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ApplicationLogNativeTest {
    private val appender = KotlinLoggingConfiguration.direct.appender
    private val level = KotlinLoggingConfiguration.direct.logLevel
    private val events = mutableListOf<KLoggingEvent>()

    init {
        KotlinLoggingConfiguration.direct.appender =
            object : Appender {
                override fun log(loggingEvent: KLoggingEvent) {
                    events += loggingEvent
                }
            }
    }

    @AfterTest
    fun restore() {
        KotlinLoggingConfiguration.direct.appender = appender
        KotlinLoggingConfiguration.direct.logLevel = level
    }

    @Test
    fun `Ktor's lines and the application's log go through kotlin-logging`() =
        runTest {
            val server =
                KtorLambdaServer {
                    log.warn("module loaded")
                    routing { get("/") { call.respondText("ok") } }
                }

            server.handle(LambdaHttpRequest("GET", "/", "", Headers.Empty, ByteArray(0), "HTTP/1.1", "127.0.0.1"), EmptyContext, {}) {}

            val logged = events.filter { it.loggerName == APPLICATION_LOG_NAME }
            assertTrue(logged.any { it.level == Level.WARN && it.message == "module loaded" }, "$events")
            assertTrue(logged.any { it.level == Level.INFO && it.message.orEmpty().startsWith("Application started") }, "$events")
        }

    @Test
    fun `the application's log is at kotlin-logging's level`() {
        KotlinLoggingConfiguration.direct.logLevel = Level.WARN

        assertEquals(LogLevel.WARN, applicationLog().level)
    }
}
