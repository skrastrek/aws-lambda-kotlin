package io.skrastrek.aws.lambda.kotlin.runtime

import kotlinx.coroutines.runBlocking
import kotlinx.io.writeString
import java.io.InputStream
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Reads the raw request off a socket, since an HTTP server library hides the trailers this is about. */
class StreamingResponseTest {
    private class Request(
        val head: List<String>,
        val body: String,
        val trailers: Map<String, String>,
    )

    private fun serve(
        status: String,
        write: suspend (kotlinx.io.Sink) -> Unit,
    ): Pair<Request, Throwable?> {
        val server = ServerSocket(0)
        val request = CompletableFuture<Request>()
        thread {
            server.accept().use { socket ->
                val input = socket.getInputStream()
                val head = generateSequence { input.line() }.takeWhile { it.isNotEmpty() }.toList()
                val body = StringBuilder()
                while (true) {
                    val size = input.line().toInt(16)
                    if (size == 0) break
                    body.append(input.readNBytes(size).decodeToString())
                    input.line()
                }
                val trailers =
                    generateSequence { input.line() }
                        .takeWhile { it.isNotEmpty() }
                        .associate { it.substringBefore(": ") to it.substringAfter(": ") }
                request.complete(Request(head, body.toString(), trailers))
                socket.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: 0\r\n\r\n".toByteArray())
            }
        }
        val failure =
            runCatching { runBlocking { postStreaming("http://localhost:${server.localPort}/2018-06-01/runtime", "req-1", write) } }
                .exceptionOrNull()
        server.close()
        return request.get() to failure
    }

    private fun InputStream.line() =
        generateSequence { read().takeIf { it >= 0 } }
            .takeWhile { it != '\n'.code }
            .map { it.toChar() }
            .joinToString("")
            .removeSuffix("\r")

    @Test
    fun `a streamed response declares its trailers and ends with an empty last chunk`() {
        val (request, failure) = serve("202 Accepted") { it.writeString("hello") }

        assertEquals(null, failure)
        assertEquals("POST /2018-06-01/runtime/invocation/req-1/response HTTP/1.1", request.head.first())
        assertTrue("Lambda-Runtime-Function-Response-Mode: streaming" in request.head)
        assertTrue("Transfer-Encoding: chunked" in request.head)
        assertTrue("Trailer: Lambda-Runtime-Function-Error-Type, Lambda-Runtime-Function-Error-Body" in request.head)
        assertEquals("hello", request.body)
        assertEquals(emptyMap(), request.trailers)
    }

    @Test
    fun `a handler failure after streaming began goes to Lambda as trailers`() {
        val (request, failure) =
            serve("202 Accepted") {
                it.writeString("partial")
                it.flush()
                error("broke mid-stream")
            }

        assertIs<ResponseStarted>(failure)
        assertEquals("broke mid-stream", failure.cause.message)
        assertEquals("partial", request.body)
        assertEquals("java.lang.IllegalStateException", request.trailers["Lambda-Runtime-Function-Error-Type"])
        val body = Base64.decode(request.trailers.getValue("Lambda-Runtime-Function-Error-Body")).decodeToString()
        assertTrue(""""errorMessage":"broke mid-stream"""" in body, body)
        assertTrue(""""errorType":"java.lang.IllegalStateException"""" in body, body)
    }

    @Test
    fun `a rejected streamed response fails as started`() {
        val (_, failure) = serve("413 Payload Too Large") { it.writeString("too much") }

        assertIs<ResponseStarted>(failure)
        val cause = assertIs<RuntimeApiException>(failure.cause)
        assertEquals(413, cause.statusCode)
    }
}
