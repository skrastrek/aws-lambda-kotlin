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

    private fun init(logging: LambdaLogging = LambdaLogging.fromEnvironment()): Appender {
        var duringCreate: Appender? = null
        LambdaNativeRuntime.init("http://127.0.0.1:9/2018-06-01/runtime", logging) {
            duringCreate = KotlinLoggingConfiguration.direct.appender
            LambdaNativeRuntime.BufferedResponse(RequestStreamHandler { _, _, _ -> }, "http://127.0.0.1:9/2018-06-01/runtime")
        }
        return duringCreate!!
    }

    @Test
    fun `fromEnvironment logs JSON when the function's log format is JSON`() {
        setenv("AWS_LAMBDA_LOG_FORMAT", "JSON", 1)

        assertSame(LambdaJsonAppender, init())
    }

    @Test
    fun `fromEnvironment logs Lambda's text layout for the Text format`() {
        setenv("AWS_LAMBDA_LOG_FORMAT", "Text", 1)

        assertSame(LambdaTextAppender, init())
    }

    @Test
    fun `an application's logging is installed before create runs`() {
        setenv("AWS_LAMBDA_LOG_FORMAT", "JSON", 1)

        assertSame(own, init(LambdaLogging.appender(own)))
    }
}
