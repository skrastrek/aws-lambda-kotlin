package io.skrastrek.aws.lambda.kotlin.ktor

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.sse.SSE
import io.ktor.server.sse.sse
import io.ktor.sse.ServerSentEvent
import io.ktor.utils.io.writeStringUtf8
import io.skrastrek.aws.lambda.kotlin.core.EmptyContext
import io.skrastrek.aws.lambda.kotlin.core.defaultJson
import io.skrastrek.aws.lambda.kotlin.coroutines.SuspendingRequestStreamHandler
import io.skrastrek.aws.lambda.kotlin.coroutines.handle
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayEventRequestContextV1
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayEventRequestContextV2
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV1Event
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV2Event
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.io.writeString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every byte value, nulls included, and larger than a ByteChannel's buffer. */
private val FILE = ByteArray(1 shl 20) { it.toByte() }

private fun Application.testModule() {
    install(SSE)
    routing {
        sse("/sse") {
            repeat(2) { send(ServerSentEvent("event $it")) }
        }
        get("/") { call.respondText("root") }
        get("/hello/{name}") {
            call.response.cookies.append("session", "abc")
            call.respondText("Hello ${call.parameters["name"]}, ${call.request.queryParameters.getAll("q")}")
        }
        post("/echo") { call.respondText(call.receiveText(), ContentType.Text.Plain) }
        get("/binary") { call.respondBytes(byteArrayOf(0xFF.toByte(), 0x00)) }
        get("/context") { call.respondText(call.attributes[ApiGatewayProxyV2EventKey].requestContext.requestId) }
        get("/boom") { error("boom") }
        get("/cookies") {
            call.response.headers.append("Set-Cookie", "a=1")
            call.response.headers.append("Set-Cookie", "b=2")
            call.respondText("ok")
        }
        get("/ndjson") {
            call.respondBytesWriter(ContentType("application", "x-ndjson")) {
                repeat(3) {
                    writeStringUtf8("{\"n\":$it}\n")
                    flush()
                }
            }
        }
        get("/file") { call.respondBytes(FILE, ContentType.Application.OctetStream) }
        get("/stream") {
            call.respondBytesWriter(ContentType.Text.EventStream) {
                writeStringUtf8("data: 1\n\n")
                flush()
                writeStringUtf8("data: 2\n\n")
            }
        }
    }
}

private object V1Handler : KtorApiGatewayProxyV1Handler({ testModule() })

private object V1StreamHandler : KtorApiGatewayProxyV1StreamHandler({ testModule() })

private object V1UnstrippedHandler : KtorApiGatewayProxyV1Handler({ testModule() }, stripBasePath = false)

private object FunctionUrlStreamHandler : KtorFunctionUrlStreamHandler({ testModule() })

private object V2Handler : KtorApiGatewayProxyV2Handler({ testModule() })

class KtorApiGatewayHandlersTest {
    @Test
    fun `initialize starts the application once before the first request`() =
        runTest {
            var starts = 0
            val handler =
                KtorApiGatewayProxyV2Handler({
                    starts++
                    testModule()
                })

            handler.initialize()
            assertEquals(1, starts)

            assertEquals("root", handler.handle(v2Event("GET", "/")).body)
            assertEquals(1, starts)
        }

    @Test
    fun `the first request starts an application that was never initialized`() =
        runTest {
            var starts = 0
            val handler =
                KtorApiGatewayProxyV2Handler({
                    starts++
                    testModule()
                })

            assertEquals(0, starts)
            assertEquals("root", handler.handle(v2Event("GET", "/")).body)
            assertEquals("root", handler.handle(v2Event("GET", "/")).body)
            assertEquals(1, starts)
        }

    @Test
    fun `v2 routes path and query and returns cookies`() =
        runTest {
            val result = V2Handler.handle(v2Event("GET", "/hello/world", "q=a%20b&q=c"))

            assertEquals(200, result.statusCode)
            assertEquals("Hello world, [a b, c]", result.body)
            assertEquals(false, result.isBase64Encoded)
            assertEquals(listOf("session=abc; \$x-enc=URI_ENCODING"), result.cookies)
            assertTrue(result.headers.getValue("Content-Type").startsWith("text/plain"))
        }

    @Test
    fun `v2 decodes base64 request body`() =
        runTest {
            val event = v2Event("POST", "/echo", body = Base64.encode("payload".encodeToByteArray()), isBase64Encoded = true)

            assertEquals("payload", V2Handler.handle(event).body)
        }

    @Test
    fun `v2 base64 encodes binary response body`() =
        runTest {
            val result = V2Handler.handle(v2Event("GET", "/binary"))

            assertEquals(true, result.isBase64Encoded)
            assertEquals(Base64.encode(byteArrayOf(0xFF.toByte(), 0x00)), result.body)
        }

    @Test
    fun `v2 exposes the event to routes`() =
        runTest {
            assertEquals("request-id", V2Handler.handle(v2Event("GET", "/context")).body)
        }

    @Test
    fun `v2 maps missing routes and failures to status codes`() =
        runTest {
            assertEquals(HttpStatusCode.NotFound.value, V2Handler.handle(v2Event("GET", "/missing")).statusCode)
            assertEquals(HttpStatusCode.InternalServerError.value, V2Handler.handle(v2Event("GET", "/boom")).statusCode)
        }

    @Test
    fun `v1 routes path and multi-value query`() =
        runTest {
            val result =
                V1Handler.handle(
                    v1Event("GET", "/hello/world", multiValueQueryStringParameters = mapOf("q" to listOf("a b", "c"))),
                )

            assertEquals(200, result.statusCode)
            assertEquals("Hello world, [a b, c]", result.body)
            assertEquals(listOf("session=abc; \$x-enc=URI_ENCODING"), result.multiValueHeaders["Set-Cookie"])
        }

    @Test
    fun `v1 echoes request body`() =
        runTest {
            assertEquals("payload", V1Handler.handle(v1Event("POST", "/echo", body = "payload")).body)
        }

    @Test
    fun `v1 strips a base path mapping before routing`() =
        runTest {
            val event = v1Event("GET", "/media/v1/hello/world", pathParameters = mapOf("proxy" to "hello/world"))

            assertEquals("Hello world, null", V1Handler.handle(event).body)
        }

    @Test
    fun `v1 strips a base path mapping for a resource with named parameters`() =
        runTest {
            val event =
                v1Event("GET", "/media/v1/hello/world", resource = "/hello/{name}", pathParameters = mapOf("name" to "world"))

            assertEquals("Hello world, null", V1Handler.handle(event).body)
        }

    @Test
    fun `v1 routes the root of a base path mapping to the root`() =
        runTest {
            assertEquals("root", V1Handler.handle(v1Event("GET", "/media/v1", resource = "/", pathParameters = emptyMap())).body)
        }

    @Test
    fun `v1 routes the event path as it is when stripping is off`() =
        runTest {
            val event = v1Event("GET", "/media/v1/hello/world", pathParameters = mapOf("proxy" to "hello/world"))

            assertEquals(404, V1UnstrippedHandler.handle(event).statusCode)
        }

    @Test
    fun `v1 stream strips a base path mapping before routing`() =
        runTest {
            val (metadata, body) = stream(v1Event("GET", "/assistant/v1/sse", pathParameters = mapOf("proxy" to "sse")))

            assertEquals(200, metadata["statusCode"]!!.jsonPrimitive.int)
            assertEquals("data: event 0\r\n\r\ndata: event 1\r\n\r\n", body)
        }

    @Test
    fun `routing path is the resource filled in with the path parameters`() {
        assertEquals("/images/1", v1Event("GET", "/media/v1/images/1", pathParameters = mapOf("proxy" to "images/1")).routingPath())
        assertEquals("/images/1", v1Event("GET", "/images/1").routingPath())
        assertEquals(
            "/events/e1/posts/p1",
            v1Event(
                "GET",
                "/event/v1/events/e1/posts/p1",
                resource = "/events/{eventId}/posts/{postId}",
                pathParameters = mapOf("eventId" to "e1", "postId" to "p1"),
            ).routingPath(),
        )
        assertEquals("/", v1Event("GET", "/media/v1", resource = "/", pathParameters = emptyMap()).routingPath())
    }

    @Test
    fun `routing path falls back to the event path when it cannot be derived`() {
        // A parameter the resource names but the event lacks.
        assertEquals("/media/v1/images/1", v1Event("GET", "/media/v1/images/1", pathParameters = emptyMap()).routingPath())
        // The path and the parameter encode a character differently.
        assertEquals(
            "/media/v1/images/a%20b",
            v1Event("GET", "/media/v1/images/a%20b", pathParameters = mapOf("proxy" to "images/a b")).routingPath(),
        )
    }

    @Test
    fun `v1 stream writes metadata and delimiter before body`() =
        runTest {
            val (metadata, body) = stream(v1Event("GET", "/stream"))

            assertEquals(200, metadata["statusCode"]!!.jsonPrimitive.int)
            assertEquals("text/event-stream", metadata["headers"]!!.jsonObject["Content-Type"]!!.jsonPrimitive.content)
            assertEquals(null, metadata["multiValueHeaders"])
            assertEquals("data: 1\n\ndata: 2\n\n", body)
        }

    @Test
    fun `v1 stream puts repeated headers in multiValueHeaders`() =
        runTest {
            val metadata = stream(v1Event("GET", "/cookies")).first

            assertEquals(
                listOf("a=1", "b=2"),
                metadata["multiValueHeaders"]!!.jsonObject["Set-Cookie"]!!.jsonArray.map {
                    it.jsonPrimitive.content
                },
            )
            assertEquals(null, metadata["headers"]!!.jsonObject["Set-Cookie"])
        }

    @Test
    fun `v1 stream serves the SSE plugin`() =
        runTest {
            val (metadata, body) = stream(v1Event("GET", "/sse"))
            val headers = metadata["headers"]!!.jsonObject

            assertEquals(200, metadata["statusCode"]!!.jsonPrimitive.int)
            assertEquals("text/event-stream", headers["Content-Type"]!!.jsonPrimitive.content)
            assertEquals("data: event 0\r\n\r\ndata: event 1\r\n\r\n", body)
        }

    @Test
    fun `v1 stream passes NDJSON through line by line`() =
        runTest {
            val (metadata, body) = stream(v1Event("GET", "/ndjson"))

            assertEquals("application/x-ndjson", metadata["headers"]!!.jsonObject["Content-Type"]!!.jsonPrimitive.content)
            assertEquals("{\"n\":0}\n{\"n\":1}\n{\"n\":2}\n", body)
        }

    @Test
    fun `v1 stream passes binary bodies larger than the channel buffer through unchanged`() =
        runTest {
            val (metadata, body) = streamBytes(v1Event("GET", "/file"))
            val headers = metadata["headers"]!!.jsonObject

            assertEquals("application/octet-stream", headers["Content-Type"]!!.jsonPrimitive.content)
            assertEquals(FILE.size.toString(), headers["Content-Length"]!!.jsonPrimitive.content)
            assertContentEquals(FILE, body)
        }

    @Test
    fun `v1 stream reports status of a response without body`() =
        runTest {
            assertEquals(404, stream(v1Event("GET", "/missing")).first["statusCode"]!!.jsonPrimitive.int)
        }

    @Test
    fun `function url stream writes headers and cookies before body`() =
        runTest {
            val (metadata, body) =
                stream(
                    FunctionUrlStreamHandler,
                    defaultJson.encodeToString(ApiGatewayProxyV2Event.serializer(), v2Event("GET", "/cookies")),
                )

            assertEquals(200, metadata["statusCode"]!!.jsonPrimitive.int)
            assertTrue(metadata["headers"]!!.jsonObject["Content-Type"]!!.jsonPrimitive.content.startsWith("text/plain"))
            assertEquals(null, metadata["headers"]!!.jsonObject["Set-Cookie"])
            assertEquals(listOf("a=1", "b=2"), metadata["cookies"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertEquals("ok", body)
        }

    @Test
    fun `function url stream exposes the event to routes`() =
        runTest {
            val event = defaultJson.encodeToString(ApiGatewayProxyV2Event.serializer(), v2Event("GET", "/context"))

            assertEquals("request-id", stream(FunctionUrlStreamHandler, event).second)
        }

    private suspend fun stream(event: ApiGatewayProxyV1Event) =
        streamBytes(event).let { (metadata, body) ->
            metadata to
                body.decodeToString()
        }

    private suspend fun streamBytes(event: ApiGatewayProxyV1Event) =
        streamBytes(V1StreamHandler, defaultJson.encodeToString(ApiGatewayProxyV1Event.serializer(), event))

    private suspend fun stream(
        handler: SuspendingRequestStreamHandler,
        event: String,
    ) = streamBytes(handler, event).let { (metadata, body) -> metadata to body.decodeToString() }

    private suspend fun streamBytes(
        handler: SuspendingRequestStreamHandler,
        event: String,
    ): Pair<JsonObject, ByteArray> {
        val input = Buffer().apply { writeString(event) }
        val output = Buffer()
        handler.handle(input, output, EmptyContext)
        val bytes = output.readByteArray()
        val delimiter = (0..bytes.size - 8).first { i -> (0 until 8).all { bytes[i + it] == 0.toByte() } }
        val metadata = Json.parseToJsonElement(bytes.copyOfRange(0, delimiter).decodeToString()).jsonObject
        return metadata to bytes.copyOfRange(delimiter + 8, bytes.size)
    }
}

private fun v2Event(
    method: String,
    path: String,
    query: String = "",
    body: String? = null,
    isBase64Encoded: Boolean = false,
) = ApiGatewayProxyV2Event(
    version = "2.0",
    routeKey = "\$default",
    rawPath = path,
    rawQueryString = query,
    headers = mapOf("host" to "example.com"),
    requestContext =
        ApiGatewayEventRequestContextV2(
            accountId = "123456789012",
            apiId = "api",
            domainName = "example.com",
            domainPrefix = "example",
            http = ApiGatewayEventRequestContextV2.Http(method, path, "HTTP/1.1", "192.0.2.1", "test"),
            requestId = "request-id",
            routeKey = "\$default",
            stage = "\$default",
            timeEpoch = 0,
        ),
    body = body,
    isBase64Encoded = isBase64Encoded,
)

/**
 * An event as API Gateway sends it for a `{proxy+}` resource: [path] may carry a custom domain's base path mapping,
 * [proxy] is the part the resource matched.
 */
private fun v1Event(
    method: String,
    path: String,
    multiValueQueryStringParameters: Map<String, List<String>> = emptyMap(),
    body: String? = null,
    resource: String = "/{proxy+}",
    pathParameters: Map<String, String> = mapOf("proxy" to path.removePrefix("/")),
) = ApiGatewayProxyV1Event(
    resource = resource,
    pathParameters = pathParameters,
    path = path,
    httpMethod = method,
    headers = mapOf("Host" to "example.com"),
    multiValueQueryStringParameters = multiValueQueryStringParameters,
    requestContext =
        ApiGatewayEventRequestContextV1(
            accountId = "123456789012",
            apiId = "api",
            domainName = "example.com",
            domainPrefix = "example",
            extendedRequestId = "extended",
            httpMethod = method,
            identity = ApiGatewayEventRequestContextV1.Identity(sourceIp = "192.0.2.1"),
            path = "/prod$path",
            protocol = "HTTP/1.1",
            requestId = "request-id",
            requestTime = "",
            requestTimeEpoch = 0,
            resourcePath = resource,
            stage = "prod",
        ),
    body = body,
    isBase64Encoded = false,
)
