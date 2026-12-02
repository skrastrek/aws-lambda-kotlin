package io.skrastrek.aws.lambda.kotlin.runtime

import io.github.oshai.kotlinlogging.Appender
import io.github.oshai.kotlinlogging.KLoggingEvent
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.skrastrek.aws.lambda.kotlin.core.RequestStreamHandler
import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix.setenv
import platform.posix.unsetenv
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertSame

@OptIn(ExperimentalForeignApi::class)
class InitLoggingNativeTest {
    private val appender = KotlinLoggingConfiguration.direct.appender
    private val own =
        object : Appender {
            override fun log(loggingEvent: KLoggingEvent) = Unit
        }

    @AfterTest
    fun restore() {
        unsetenv("AWS_LAMBDA_LOG_FORMAT")
        KotlinLoggingConfiguration.direct.appender = appender
    }

    private fun init(installJsonLogging: Boolean = true) {
        LambdaNativeRuntime.init("http://127.0.0.1:9/2018-06-01/runtime", installJsonLogging) {
            LambdaNativeRuntime.BufferedResponse(RequestStreamHandler { _, _, _ -> }, "http://127.0.0.1:9/2018-06-01/runtime")
        }
    }

    @Test
    fun `init installs JSON logging when the function's log format is JSON`() {
        setenv("AWS_LAMBDA_LOG_FORMAT", "JSON", 1)

        init()

        assertSame(LambdaJsonAppender, KotlinLoggingConfiguration.direct.appender)
    }

    @Test
    fun `init leaves the logging setup alone for the Text format`() {
        setenv("AWS_LAMBDA_LOG_FORMAT", "Text", 1)
        KotlinLoggingConfiguration.direct.appender = own

        init()

        assertSame(own, KotlinLoggingConfiguration.direct.appender)
    }

    @Test
    fun `init leaves an application's own appender when told to`() {
        setenv("AWS_LAMBDA_LOG_FORMAT", "JSON", 1)
        KotlinLoggingConfiguration.direct.appender = own

        init(installJsonLogging = false)

        assertSame(own, KotlinLoggingConfiguration.direct.appender)
    }
}
