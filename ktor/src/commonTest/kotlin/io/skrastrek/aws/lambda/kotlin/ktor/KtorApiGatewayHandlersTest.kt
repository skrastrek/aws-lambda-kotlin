package io.skrastrek.aws.lambda.kotlin.ktor

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.skrastrek.aws.lambda.kotlin.coroutines.handle
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayEventRequestContextV1
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayEventRequestContextV2
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV1Event
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV2Event
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun Application.testModule() {
    routing {
        get("/hello/{name}") {
            call.response.cookies.append("session", "abc")
            call.respondText("Hello ${call.parameters["name"]}, ${call.request.queryParameters.getAll("q")}")
        }
        post("/echo") { call.respondText(call.receiveText(), ContentType.Text.Plain) }
        get("/binary") { call.respondBytes(byteArrayOf(0xFF.toByte(), 0x00)) }
        get("/context") { call.respondText(call.attributes[ApiGatewayProxyV2EventKey].requestContext.requestId) }
        get("/boom") { error("boom") }
    }
}

private object V1Handler : KtorApiGatewayProxyV1Handler({ testModule() })

private object V2Handler : KtorApiGatewayProxyV2Handler({ testModule() })

class KtorApiGatewayHandlersTest {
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

private fun v1Event(
    method: String,
    path: String,
    multiValueQueryStringParameters: Map<String, List<String>> = emptyMap(),
    body: String? = null,
) = ApiGatewayProxyV1Event(
    resource = "/{proxy+}",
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
            resourcePath = "/{proxy+}",
            stage = "prod",
        ),
    body = body,
    isBase64Encoded = false,
)
