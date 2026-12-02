package io.skrastrek.aws.lambda.kotlin.coroutines

import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.core.LambdaLogContext
import io.skrastrek.aws.lambda.kotlin.core.asContext
import io.skrastrek.aws.lambda.kotlin.core.withLambdaLogContext
import kotlinx.coroutines.runBlocking
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import java.io.InputStream
import java.io.OutputStream
import com.amazonaws.services.lambda.runtime.Context as AwsContext
import com.amazonaws.services.lambda.runtime.RequestStreamHandler as AwsRequestStreamHandler

actual interface SuspendingRequestStreamHandler : AwsRequestStreamHandler {
    actual suspend fun handle(
        input: Source,
        output: Sink,
        context: Context,
    )

    /** AWS's entry point. Named by the platform contract, not by us — implement [handle] instead. */
    override fun handleRequest(
        input: InputStream,
        output: OutputStream,
        context: AwsContext,
    ) = withLambdaLogContext("requestId" to context.awsRequestId) {
        runBlocking(LambdaLogContext.asContextElement()) {
            val sink = output.asSink().buffered()
            handle(input.asSource().buffered(), sink, context.asContext())
            sink.flush()
        }
    }
}
