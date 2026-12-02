package io.skrastrek.aws.lambda.kotlin.runtime

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The body the Runtime API's `/invocation/{requestId}/error` endpoint takes. */
@Serializable
internal data class ErrorRequest(
    val errorMessage: String,
    val errorType: String,
    val stackTrace: List<String>,
) {
    fun toJson() = Json.encodeToString(serializer(), this)

    companion object {
        fun of(e: Throwable) =
            ErrorRequest(
                errorMessage = e.message ?: "Unknown error",
                errorType = e::class.qualifiedName ?: "Unknown",
                stackTrace = e.stackTraceToString().lines().map { it.trim() }.filter { it.isNotEmpty() },
            )
    }
}
