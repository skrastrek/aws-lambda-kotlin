package io.skrastrek.aws.lambda.kotlin.events

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.math.roundToLong
import kotlin.time.Instant

typealias InstantAsEpochSeconds =
    @Serializable(with = InstantAsEpochSecondsSerializer::class)
    Instant

object InstantAsEpochSecondsSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("io.skrastrek.aws.lambda.kotlin.events.InstantAsEpochSeconds", PrimitiveKind.DOUBLE)

    override fun serialize(
        encoder: Encoder,
        value: Instant,
    ) {
        encoder.encodeDouble(value.toEpochMilliseconds() / 1000.0)
    }

    override fun deserialize(decoder: Decoder) = Instant.fromEpochMilliseconds((decoder.decodeDouble() * 1000).roundToLong())
}

/** Epoch milliseconds sent as a JSON string, as SQS sends `SentTimestamp` (`"1545082649183"`). */
typealias InstantAsEpochMillisString =
    @Serializable(with = InstantAsEpochMillisStringSerializer::class)
    Instant

object InstantAsEpochMillisStringSerializer : KSerializer<Instant> {
    override val descriptor =
        PrimitiveSerialDescriptor("io.skrastrek.aws.lambda.kotlin.events.InstantAsEpochMillisString", PrimitiveKind.STRING)

    override fun serialize(
        encoder: Encoder,
        value: Instant,
    ) {
        encoder.encodeString(value.toEpochMilliseconds().toString())
    }

    override fun deserialize(decoder: Decoder) = Instant.fromEpochMilliseconds(decoder.decodeString().toLong())
}
