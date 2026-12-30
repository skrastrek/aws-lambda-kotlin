@file:OptIn(ExperimentalSerializationApi::class)

package io.skrastrek.aws.lambda.kotlin.ktor

import io.ktor.http.Headers
import io.ktor.http.HeadersBuilder
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.ParametersBuilder
import io.ktor.http.formUrlEncode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.util.AttributeKey
import io.ktor.util.Attributes
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.toByteArray
import io.skrastrek.aws.lambda.kotlin.core.Context
import io.skrastrek.aws.lambda.kotlin.coroutines.InitializingHandler
import io.skrastrek.aws.lambda.kotlin.coroutines.SuspendingRequestStreamHandler
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV1Event
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV1Result
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV1Serializers
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV2Event
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV2Result
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV2Serializers
import io.skrastrek.aws.lambda.kotlin.events.coroutines.ApiGatewayProxyV1SuspendingRequestHandler
import io.skrastrek.aws.lambda.kotlin.events.coroutines.ApiGatewayProxyV2SuspendingRequestHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.io.decodeFromSource
import kotlinx.serialization.json.put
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
 *
 * A custom domain's base path mapping (e.g. `/media/v1/events` reaching the API as `/events`) is removed before routing, so
 * routes are written relative to the API, as in its OpenAPI document; see [routingPath]. Pass [stripBasePath] `false`
 * to route the event's `path` as it is.
 */
open class KtorApiGatewayProxyV1Handler(
    module: suspend Application.() -> Unit,
    private val stripBasePath: Boolean = true,
) : ApiGatewayProxyV1SuspendingRequestHandler,
    InitializingHandler {
    private val server = KtorLambdaServer(module)

    override suspend fun initialize() {
        server.start()
    }

    override suspend fun handle(
        input: ApiGatewayProxyV1Event,
        context: Context,
    ): ApiGatewayProxyV1Result {
        val response =
            server.handleBuffered(input.toHttpRequest(stripBasePath), context) { put(ApiGatewayProxyV1EventKey, input) }
        val (body, isBase64Encoded) = response.encodedBody()
        return ApiGatewayProxyV1Result(
            statusCode = response.status.value,
            multiValueHeaders = response.headers.entries().associate { it.key to it.value },
            body = body,
            isBase64Encoded = isBase64Encoded,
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
) : ApiGatewayProxyV2SuspendingRequestHandler,
    InitializingHandler {
    private val server = KtorLambdaServer(module)

    override suspend fun initialize() {
        server.start()
    }

    override suspend fun handle(
        input: ApiGatewayProxyV2Event,
        context: Context,
    ): ApiGatewayProxyV2Result {
        val response =
            server.handleBuffered(input.toHttpRequest(), context) { put(ApiGatewayProxyV2EventKey, input) }
        val (body, isBase64Encoded) = response.encodedBody()
        return ApiGatewayProxyV2Result(
            statusCode = response.status.value,
            headers = response.headers.v2Headers(),
            cookies = response.headers.v2Cookies(),
            body = body,
            isBase64Encoded = isBase64Encoded,
        )
    }
}

/**
 * Streams a REST API (payload format 1.0) proxy integration's response from a Ktor application: the status and
 * headers go out as soon as the route starts its body, and each chunk the route flushes follows as it is written.
 *
 * ```
 * class Handler : KtorApiGatewayProxyV1StreamHandler({
 *     install(SSE)
 *     routing {
 *         sse("/events") {
 *             repeat(6) {
 *                 send(ServerSentEvent("this is SSE #$it"))
 *                 delay(1000)
 *             }
 *         }
 *     }
 * })
 *
 * fun main() = LambdaNativeRuntime.init { LambdaNativeRuntime.StreamResponse(Handler()) }.start()
 * ```
 *
 * Run it on `LambdaNativeRuntime.StreamResponse`, behind an integration whose response transfer mode is `STREAM`.
 * Lambda's managed Java runtime cannot stream, so on the JVM the response would arrive buffered in a format a
 * buffered integration rejects. Once the body has started, a route that fails cannot change the status: the client
 * sees a truncated body.
 *
 * The original event is available to routes as `call.attributes[ApiGatewayProxyV1EventKey]`.
 *
 * A custom domain's base path mapping (e.g. `/assistant/v1/events` reaching the API as `/events`) is removed before routing, so
 * routes are written relative to the API, as in its OpenAPI document; see [routingPath]. Pass [stripBasePath] `false`
 * to route the event's `path` as it is.
 */
open class KtorApiGatewayProxyV1StreamHandler(
    module: suspend Application.() -> Unit,
    private val stripBasePath: Boolean = true,
) : SuspendingRequestStreamHandler,
    ApiGatewayProxyV1Serializers,
    InitializingHandler {
    private val server = KtorLambdaServer(module)

    override suspend fun initialize() {
        server.start()
    }

    override suspend fun handle(
        input: Source,
        output: Sink,
        context: Context,
    ) {
        val event = withContext(Dispatchers.IO) { json.decodeFromSource(deserializer, input) }
        server.stream(event.toHttpRequest(stripBasePath), context, { put(ApiGatewayProxyV1EventKey, event) }, output) { response ->
            // A header with one value goes in `headers`; only one with several, such as `Set-Cookie`, needs
            // `multiValueHeaders`.
            val (single, multi) = response.headers.entries().partition { it.value.size == 1 }
            put("headers", JsonObject(single.associate { (k, v) -> k to JsonPrimitive(v.single()) }))
            if (multi.isNotEmpty()) {
                put("multiValueHeaders", JsonObject(multi.associate { (k, v) -> k to JsonArray(v.map(::JsonPrimitive)) }))
            }
        }
    }
}

/**
 * Streams a Lambda Function URL's response (payload format 2.0) from a Ktor application: the status and headers go
 * out as soon as the route starts its body, and each chunk the route flushes follows as it is written.
 *
 * ```
 * class Handler : KtorFunctionUrlStreamHandler({
 *     routing { get("/events") { call.respondBytesWriter { writeStringUtf8("hello"); flush() } } }
 * })
 *
 * fun main() = LambdaNativeRuntime.init { LambdaNativeRuntime.StreamResponse(Handler()) }.start()
 * ```
 *
 * Run it on `LambdaNativeRuntime.StreamResponse`, behind a Function URL whose invoke mode is `RESPONSE_STREAM`.
 * Lambda's managed Java runtime cannot stream. Once the body has started, a route that fails cannot change the
 * status: the client sees a truncated body.
 *
 * The original event is available to routes as `call.attributes[ApiGatewayProxyV2EventKey]`.
 */
open class KtorFunctionUrlStreamHandler(
    module: suspend Application.() -> Unit,
) : SuspendingRequestStreamHandler,
    ApiGatewayProxyV2Serializers,
    InitializingHandler {
    private val server = KtorLambdaServer(module)

    override suspend fun initialize() {
        server.start()
    }

    override suspend fun handle(
        input: Source,
        output: Sink,
        context: Context,
    ) {
        val event = withContext(Dispatchers.IO) { json.decodeFromSource(deserializer, input) }
        server.stream(event.toHttpRequest(), context, { put(ApiGatewayProxyV2EventKey, event) }, output) { response ->
            put("headers", JsonObject(response.headers.v2Headers().mapValues { JsonPrimitive(it.value) }))
            val cookies = response.headers.v2Cookies()
            if (cookies.isNotEmpty()) put("cookies", JsonArray(cookies.map(::JsonPrimitive)))
        }
    }
}

/**
 * Writes the metadata Lambda reads before a streamed body, the status plus what [metadata] adds, then the 8 null bytes
 * that end it, then the body as the route flushes it.
 */
private suspend fun KtorLambdaServer.stream(
    request: LambdaHttpRequest,
    context: Context,
    attributes: Attributes.() -> Unit,
    output: Sink,
    metadata: JsonObjectBuilder.(LambdaHttpResponse) -> Unit,
) = handle(request, context, attributes) { response ->
    val prelude =
        buildJsonObject {
            put("statusCode", response.status.value)
            metadata(response)
        }
    withContext(Dispatchers.IO) {
        output.write(prelude.toString().encodeToByteArray() + ByteArray(8))
        output.flush()
        val buffer = ByteArray(8192)
        while (true) {
            val read = response.body.readAvailable(buffer)
            if (read == -1) break
            output.write(buffer, 0, read)
            output.flush()
        }
    }
}

// Payload 2.0 has no multi-value headers: values are comma-joined, and cookies get their own field.
private fun Headers.v2Headers() =
    entries()
        .filterNot { it.key.equals(HttpHeaders.SetCookie, ignoreCase = true) }
        .associate { it.key to it.value.joinToString(",") }

private fun Headers.v2Cookies() = getAll(HttpHeaders.SetCookie).orEmpty()

private class BufferedHttpResponse(
    val status: HttpStatusCode,
    val headers: Headers,
    val body: ByteArray,
)

private suspend fun KtorLambdaServer.handleBuffered(
    request: LambdaHttpRequest,
    context: Context,
    attributes: Attributes.() -> Unit,
): BufferedHttpResponse {
    lateinit var buffered: BufferedHttpResponse
    handle(request, context, attributes) { buffered = BufferedHttpResponse(it.status, it.headers, it.body.toByteArray()) }
    return buffered
}

private fun ApiGatewayProxyV1Event.toHttpRequest(stripBasePath: Boolean): LambdaHttpRequest {
    // The multi-value maps are a superset of the single-value ones whenever API Gateway sends them.
    val headers = HeadersBuilder().apply { multiValueHeaders.ifEmptyUse(headers).forEach { (k, v) -> appendAll(k, v) } }
    // API Gateway decodes the query string; re-encode it so both payload formats reach Ktor the same way.
    val query =
        ParametersBuilder().apply {
            multiValueQueryStringParameters.ifEmptyUse(queryStringParameters).forEach { (k, v) ->
                appendAll(k, v)
            }
        }
    return LambdaHttpRequest(
        method = httpMethod,
        path = if (stripBasePath) routingPath() else path,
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

/**
 * The request path relative to the API: [ApiGatewayProxyV1Event.path] without a custom domain's base path mapping.
 *
 * A REST API puts the mapping in `path` (`/media/v1/events/1`), but the matched [ApiGatewayProxyV1Event.resource]
 * (`/{proxy+}`, `/events/{id}`) filled in with the [ApiGatewayProxyV1Event.pathParameters] is the path relative to the
 * API (`/events/1`). That is used when `path` ends with it, as it does whatever the mapping, or none; otherwise, e.g.
 * when the two encode a character differently, `path` is used as it is.
 */
internal fun ApiGatewayProxyV1Event.routingPath(): String {
    if (resource == "/") return "/"
    val apiPath =
        resource
            .split('/')
            .map { segment ->
                if (segment.startsWith('{') && segment.endsWith('}')) {
                    pathParameters[segment.removeSurrounding("{", "}").removeSuffix("+")] ?: return path
                } else {
                    segment
                }
            }.joinToString("/")
    return if (path.endsWith(apiPath)) apiPath else path
}

private fun Map<String, List<String>>.ifEmptyUse(singleValues: Map<String, String>) =
    ifEmpty {
        singleValues.mapValues { listOf(it.value) }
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

/** The body as API Gateway expects it, paired with `isBase64Encoded`: valid UTF-8 as text, anything else as base64. */
private fun BufferedHttpResponse.encodedBody(): Pair<String?, Boolean> {
    if (body.isEmpty()) return null to false
    return try {
        body.decodeToString(throwOnInvalidSequence = true) to false
    } catch (_: CharacterCodingException) {
        Base64.encode(body) to true
    }
}
