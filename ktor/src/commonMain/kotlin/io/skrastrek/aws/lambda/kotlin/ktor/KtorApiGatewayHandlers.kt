package io.skrastrek.aws.lambda.kotlin.ktor

import io.ktor.http.HeadersBuilder
import io.ktor.http.HttpHeaders
import io.ktor.http.ParametersBuilder
import io.ktor.http.formUrlEncode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.util.AttributeKey
import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV1Event
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV1Result
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV2Event
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV2Result
import io.skrastrek.aws.lambda.kotlin.events.coroutines.ApiGatewayProxyV1SuspendingRequestHandler
import io.skrastrek.aws.lambda.kotlin.events.coroutines.ApiGatewayProxyV2SuspendingRequestHandler
import kotlin.io.encoding.Base64

val LambdaContextKey = AttributeKey<Context>("LambdaContext")
val ApiGatewayProxyV1EventKey = AttributeKey<ApiGatewayProxyV1Event>("ApiGatewayProxyV1Event")
val ApiGatewayProxyV2EventKey = AttributeKey<ApiGatewayProxyV2Event>("ApiGatewayProxyV2Event")

/** The context of the Lambda invocation serving this call. */
val ApplicationCall.lambdaContext: Context get() = attributes[LambdaContextKey]

/**
 * Serves a REST API (payload format 1.0) proxy integration with a Ktor application.
 *
 * ```
 * class Handler : KtorApiGatewayProxyV1Handler({
 *     routing { get("/hello") { call.respondText("Hello") } }
 * })
 * ```
 *
 * The original event is available to routes as `call.attributes[ApiGatewayProxyV1EventKey]`.
 */
open class KtorApiGatewayProxyV1Handler(
    module: suspend Application.() -> Unit,
) : ApiGatewayProxyV1SuspendingRequestHandler {
    private val server = KtorLambdaServer(module)

    override suspend fun handle(
        input: ApiGatewayProxyV1Event,
        context: Context,
    ): ApiGatewayProxyV1Result {
        val response =
            server.handle(input.toHttpRequest()) {
                put(LambdaContextKey, context)
                put(ApiGatewayProxyV1EventKey, input)
            }
        val body = response.encodedBody()
        return ApiGatewayProxyV1Result(
            statusCode = response.status.value,
            multiValueHeaders = response.headers.entries().associate { it.key to it.value },
            body = body?.first,
            isBase64Encoded = body?.second ?: false,
        )
    }
}

/**
 * Serves an HTTP API (payload format 2.0) proxy integration with a Ktor application.
 *
 * ```
 * class Handler : KtorApiGatewayProxyV2Handler({
 *     routing { get("/hello") { call.respondText("Hello") } }
 * })
 * ```
 *
 * The original event is available to routes as `call.attributes[ApiGatewayProxyV2EventKey]`.
 */
open class KtorApiGatewayProxyV2Handler(
    module: suspend Application.() -> Unit,
) : ApiGatewayProxyV2SuspendingRequestHandler {
    private val server = KtorLambdaServer(module)

    override suspend fun handle(
        input: ApiGatewayProxyV2Event,
        context: Context,
    ): ApiGatewayProxyV2Result {
        val response =
            server.handle(input.toHttpRequest()) {
                put(LambdaContextKey, context)
                put(ApiGatewayProxyV2EventKey, input)
            }
        val body = response.encodedBody()
        // Payload 2.0 has no multi-value headers: values are comma-joined, and cookies get their own field.
        return ApiGatewayProxyV2Result(
            statusCode = response.status.value,
            headers =
                response.headers
                    .entries()
                    .filterNot { it.key.equals(HttpHeaders.SetCookie, ignoreCase = true) }
                    .associate { it.key to it.value.joinToString(",") },
            cookies = response.headers.getAll(HttpHeaders.SetCookie).orEmpty(),
            body = body?.first,
            isBase64Encoded = body?.second ?: false,
        )
    }
}

private fun ApiGatewayProxyV1Event.toHttpRequest(): LambdaHttpRequest {
    val headers =
        HeadersBuilder().apply {
            // multiValueHeaders is a superset of headers whenever API Gateway sends it.
            if (multiValueHeaders.isNotEmpty()) {
                multiValueHeaders.forEach { (k, v) -> appendAll(k, v) }
            } else {
                headers.forEach { (k, v) -> append(k, v) }
            }
        }
    // API Gateway decodes the query string; re-encode it so both payload formats reach Ktor the same way.
    val query =
        ParametersBuilder().apply {
            if (multiValueQueryStringParameters.isNotEmpty()) {
                multiValueQueryStringParameters.forEach { (k, v) -> appendAll(k, v) }
            } else {
                queryStringParameters.forEach { (k, v) -> append(k, v) }
            }
        }
    return LambdaHttpRequest(
        method = httpMethod,
        path = path,
        rawQuery = query.build().formUrlEncode(),
        headers = headers.build(),
        body = decodeBody(body, isBase64Encoded),
        version = requestContext.protocol,
        remoteAddress = requestContext.identity.sourceIp ?: "unknown",
    )
}

private fun ApiGatewayProxyV2Event.toHttpRequest(): LambdaHttpRequest {
    val headers =
        HeadersBuilder().apply {
            headers.forEach { (k, v) -> append(k, v) }
            if (cookies.isNotEmpty()) set(HttpHeaders.Cookie, cookies.joinToString("; "))
        }
    return LambdaHttpRequest(
        method = requestContext.http.method,
        path = rawPath,
        rawQuery = rawQueryString,
        headers = headers.build(),
        body = decodeBody(body, isBase64Encoded),
        version = requestContext.http.protocol,
        remoteAddress = requestContext.http.sourceIp,
    )
}

private fun decodeBody(
    body: String?,
    isBase64Encoded: Boolean,
): ByteArray =
    when {
        body == null -> ByteArray(0)
        isBase64Encoded -> Base64.decode(body)
        else -> body.encodeToByteArray()
    }

/** The body as API Gateway expects it: valid UTF-8 as text, anything else as base64. Null when empty. */
private fun LambdaHttpResponse.encodedBody(): Pair<String, Boolean>? {
    if (body.isEmpty()) return null
    return try {
        body.decodeToString(throwOnInvalidSequence = true) to false
    } catch (_: CharacterCodingException) {
        Base64.encode(body) to true
    }
}
