package io.skrastrek.aws.lambda.kotlin.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.Sink
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

/** A plain TCP connection to the Runtime API. */
internal interface RawConnection : AutoCloseable {
    suspend fun write(bytes: ByteArray)

    suspend fun flush()

    suspend fun readLine(): String
}

internal expect suspend fun connect(
    host: String,
    port: Int,
): RawConnection

/**
 * The response has begun, so the failure must not go to `/invocation/{id}/error`: the Runtime API accepts that only
 * before a response starts. A handler failure has already reached Lambda as trailers.
 */
internal class ResponseStarted(
    override val cause: Throwable,
) : Exception(cause)

private const val ERROR_TYPE = "Lambda-Runtime-Function-Error-Type"
private const val ERROR_BODY = "Lambda-Runtime-Function-Error-Body"

/**
 * Posts a streamed response as hand-framed HTTP/1.1 chunked encoding. Neither the JDK's HTTP client nor Ktor's can
 * send request trailers, and trailers are the only way the Runtime API takes an error once streaming has begun.
 */
internal suspend fun postStreaming(
    baseUrl: String,
    requestId: String,
    write: suspend (Sink) -> Unit,
) {
    val (authority, basePath) = baseUrl.removePrefix("http://").split("/", limit = 2)
    val connection = connect(authority.substringBeforeLast(':'), authority.substringAfterLast(':', "80").toInt())
    val failure =
        try {
            connection.use {
                it.write(requestHead(authority, "/$basePath/invocation/$requestId/response"))
                val failure = streamBody(it, write)
                it.write(lastChunk(failure))
                it.flush()
                val statusLine = it.readLine()
                val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
                if (failure == null && status != 202) throw RuntimeApiException("invocation/$requestId/response", status ?: -1, statusLine)
                failure
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw ResponseStarted(e)
        }
    failure?.let { throw ResponseStarted(it) }
}

private fun requestHead(
    authority: String,
    path: String,
) = (
    "POST $path HTTP/1.1\r\n" +
        "Host: $authority\r\n" +
        "Lambda-Runtime-Function-Response-Mode: streaming\r\n" +
        "Content-Type: application/vnd.awslambda.http-integration-response\r\n" +
        "Transfer-Encoding: chunked\r\n" +
        "Trailer: $ERROR_TYPE, $ERROR_BODY\r\n" +
        "Connection: close\r\n\r\n"
).encodeToByteArray()

/** Returns what the handler threw, if anything; what it wrote before that is already sent. */
private suspend fun streamBody(
    connection: RawConnection,
    write: suspend (Sink) -> Unit,
): Throwable? =
    coroutineScope {
        val chunks = Channel<ByteArray>(capacity = 16)
        // The handler writes through a blocking Sink, so it runs on IO and hands chunks over.
        val handler = async(Dispatchers.IO) { runCatching { ChannelSink(chunks).buffered().use { write(it) } }.exceptionOrNull() }
        try {
            for (chunk in chunks) {
                connection.write("${chunk.size.toString(16)}\r\n".encodeToByteArray())
                connection.write(chunk)
                connection.write("\r\n".encodeToByteArray())
                connection.flush()
            }
        } finally {
            // Unblocks a handler still writing if the connection failed.
            chunks.cancel()
        }
        handler.await()
    }

/** Mirrors AWS's Node.js runtime interface client: the type, and base64 of the same JSON `/error` takes. */
private fun lastChunk(failure: Throwable?): ByteArray {
    if (failure == null) return "0\r\n\r\n".encodeToByteArray()
    val error = ErrorRequest.of(failure)
    val body = Base64.encode(Json.encodeToString(ErrorRequest.serializer(), error).encodeToByteArray())
    return "0\r\n$ERROR_TYPE: ${error.errorType}\r\n$ERROR_BODY: $body\r\n\r\n".encodeToByteArray()
}

private class ChannelSink(
    private val chunks: SendChannel<ByteArray>,
) : RawSink {
    override fun write(
        source: Buffer,
        byteCount: Long,
    ) {
        // A zero-length chunk would end the body.
        if (byteCount > 0) chunks.trySendBlocking(source.readByteArray(byteCount.toInt())).getOrThrow()
    }

    override fun flush() = Unit

    override fun close() {
        chunks.close()
    }
}
