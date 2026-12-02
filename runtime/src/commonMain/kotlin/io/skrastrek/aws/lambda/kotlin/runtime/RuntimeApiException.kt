package io.skrastrek.aws.lambda.kotlin.runtime

/** The Runtime API answered [endpoint] with a status other than the one it documents for success. */
class RuntimeApiException(
    val endpoint: String,
    val statusCode: Int,
    body: String,
) : Exception("Runtime API answered $endpoint with $statusCode: $body") {
    /** "Container error. Non-recoverable state. Runtime should exit promptly." */
    val isNonRecoverable get() = statusCode == 500
}

internal inline fun checkStatus(
    endpoint: String,
    expected: Int,
    actual: Int,
    body: () -> String,
) {
    if (actual != expected) throw RuntimeApiException(endpoint, actual, body())
}
