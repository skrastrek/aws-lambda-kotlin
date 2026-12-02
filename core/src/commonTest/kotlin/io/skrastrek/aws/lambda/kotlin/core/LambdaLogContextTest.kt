package io.skrastrek.aws.lambda.kotlin.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LambdaLogContextTest {
    @Test
    fun `nesting overrides a field and restores the outer value`() {
        withLambdaLogContext("requestId" to "req-1") {
            withLambdaLogContext("requestId" to "req-2", "arm" to "champion") {
                assertEquals(mapOf("requestId" to "req-2", "arm" to "champion"), LambdaLogContext.current())
            }
            assertEquals(mapOf("requestId" to "req-1"), LambdaLogContext.current())
        }
        assertTrue(LambdaLogContext.current().isEmpty())
    }

    @Test
    fun `a null or blank value is left out`() {
        withLambdaLogContext("requestId" to null, "arm" to " ", "component" to "job") {
            assertEquals(mapOf("component" to "job"), LambdaLogContext.current())
        }
    }

    @Test
    fun `an exception restores the context`() {
        assertFailsWith<IllegalStateException> { withLambdaLogContext("requestId" to "req-1") { error("boom") } }

        assertTrue(LambdaLogContext.current().isEmpty())
    }
}
