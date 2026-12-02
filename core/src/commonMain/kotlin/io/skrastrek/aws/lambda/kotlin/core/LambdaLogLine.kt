package io.skrastrek.aws.lambda.kotlin.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Instant

/**
 * One log event as one line of JSON in the shape Lambda's JSON log format reads: Lambda's log-level filtering
 * applies only to a line with a `level` key and an RFC 3339 `timestamp`, and a line that is already JSON is not
 * encoded again.
 *
 * [fields] are written as top-level keys after the envelope. A field named like an envelope key is left out
 * rather than allowed to replace it, since `level` and `timestamp` are what the filter reads.
 *
 * Public so an application's JVM log encoder writes the same line the Native runtime does.
 */
@Serializable(with = LambdaLogLineSerializer::class)
data class LambdaLogLine(
    val timestamp: Instant,
    val level: String,
    val message: String?,
    val logger: String,
    val fields: Map<String, String> = emptyMap(),
    val thread: String? = null,
    val error: LoggedError? = null,
) {
    /** The line as Lambda reads it: one JSON object, no newline. */
    fun encode(): String = Json.encodeToString(LambdaLogLineSerializer, this)
}

/** A logged exception as a [LambdaLogLine] carries it, its stack trace one string so it stays one log event. */
@Serializable
data class LoggedError(
    val type: String,
    val message: String? = null,
    @SerialName("stack_trace") val stackTrace: String,
)

@Serializable
private class LogLineEnvelope(
    val timestamp: String,
    val level: String,
    val message: String?,
    val logger: String,
    val thread: String? = null,
    val error: LoggedError? = null,
)

private val ENVELOPE_KEYS = LogLineEnvelope.serializer().descriptor.elementNames.toSet()

internal object LambdaLogLineSerializer : KSerializer<LambdaLogLine> {
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun serialize(
        encoder: Encoder,
        value: LambdaLogLine,
    ) {
        val json = encoder as? JsonEncoder ?: throw SerializationException("LambdaLogLine is JSON only")
        val envelope =
            json.json.encodeToJsonElement(
                LogLineEnvelope(value.timestamp.toString(), value.level, value.message, value.logger, value.thread, value.error),
            ) as JsonObject
        val fields = value.fields.filterKeys { it !in ENVELOPE_KEYS }.mapValues { JsonPrimitive(it.value) }
        json.encodeJsonElement(JsonObject(envelope + fields))
    }

    override fun deserialize(decoder: Decoder): LambdaLogLine {
        val json = decoder as? JsonDecoder ?: throw SerializationException("LambdaLogLine is JSON only")
        val line = json.decodeJsonElement() as JsonObject
        val envelope = json.json.decodeFromJsonElement<LogLineEnvelope>(JsonObject(line.filterKeys { it in ENVELOPE_KEYS }))
        return LambdaLogLine(
            timestamp = Instant.parse(envelope.timestamp),
            level = envelope.level,
            message = envelope.message,
            logger = envelope.logger,
            fields = line.filterKeys { it !in ENVELOPE_KEYS }.mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() },
            thread = envelope.thread,
            error = envelope.error,
        )
    }
}
