package io.skrastrek.aws.lambda.kotlin.durable

import io.skrastrek.aws.durable.execution.CheckpointDurableExecutionResponse
import io.skrastrek.aws.durable.execution.DurableContext
import io.skrastrek.aws.durable.execution.DurableExecutionClient
import io.skrastrek.aws.durable.execution.ExecutionState
import io.skrastrek.aws.durable.execution.OperationAction
import io.skrastrek.aws.durable.execution.OperationUpdate
import io.skrastrek.aws.durable.execution.jsonSerdes
import io.skrastrek.aws.durable.execution.step
import io.skrastrek.aws.lambda.kotlin.coroutines.handle
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.test.Test
import kotlin.test.assertEquals

private class RecordingClient : DurableExecutionClient {
    val actions = mutableListOf<OperationAction>()

    override suspend fun checkpoint(
        durableExecutionArn: String,
        checkpointToken: String,
        updates: List<OperationUpdate>,
    ): CheckpointDurableExecutionResponse {
        actions += updates.map { it.action }
        return CheckpointDurableExecutionResponse(checkpointToken)
    }

    override suspend fun getExecutionState(
        durableExecutionArn: String,
        checkpointToken: String,
        marker: String,
    ) = ExecutionState()
}

private object Greeter : DurableHandler<String, String> {
    override val inputSerdes = jsonSerdes<String>()
    override val outputSerdes = jsonSerdes<String>()
    override val durableExecutionClient = RecordingClient()

    override suspend fun handle(
        input: String,
        context: DurableContext,
    ): String = context.step("greet") { "Hello, $input!" }
}

class DurableHandlerTest {
    @Test
    fun runsTheDurableExecutionFromTheInvocationEvent() =
        runTest {
            val event =
                """
                {
                  "DurableExecutionArn": "arn:aws:lambda:eu-west-1:123456789012:function:greeter:1/durable-execution/e/1",
                  "CheckpointToken": "token",
                  "InitialExecutionState": {
                    "Operations": [
                      {"Id": "execution", "Type": "EXECUTION", "Status": "STARTED", "StartTimestamp": "2026-11-30T10:00:00Z", "ExecutionDetails": {"InputPayload": "\"World\""}}
                    ]
                  }
                }
                """.trimIndent()
            val output = Buffer()

            Greeter.handle(Buffer().apply { writeString(event) }, output)

            assertEquals("""{"Status":"SUCCEEDED","Result":"\"Hello, World!\""}""", output.readString())
            assertEquals(listOf(OperationAction.START, OperationAction.SUCCEED), Greeter.durableExecutionClient.actions)
        }
}
