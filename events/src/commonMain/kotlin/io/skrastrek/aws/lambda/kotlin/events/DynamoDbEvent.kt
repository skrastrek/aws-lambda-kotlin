package io.skrastrek.aws.lambda.kotlin.events

import io.skrastrek.aws.lambda.kotlin.core.HandlerSerializers
import io.skrastrek.aws.lambda.kotlin.core.RequestHandler
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.io.encoding.Base64

interface DynamoDbEventSerializers : HandlerSerializers<DynamoDbEvent, BatchEventResponse> {
    override val deserializer get() = DynamoDbEvent.serializer()
    override val serializer get() = BatchEventResponse.serializer()
}

interface DynamoDbEventRequestHandler :
    RequestHandler<DynamoDbEvent, BatchEventResponse>,
    DynamoDbEventSerializers

@Serializable
data class DynamoDbEvent(
    @SerialName("Records")
    val records: List<DynamoDbStreamRecord>,
)

@Serializable
data class DynamoDbStreamRecord(
    @SerialName("eventSourceARN")
    val eventSourceArn: String,
    @SerialName("eventID")
    val eventId: String,
    val eventName: DynamoDbEventName,
    val eventVersion: String,
    val eventSource: String,
    val awsRegion: String,
    @SerialName("dynamodb")
    val dynamoDb: DynamoDbStreamData,
    val userIdentity: DynamoDbUserIdentity? = null,
) : BatchEventEntry {
    override val itemIdentifier = dynamoDb.sequenceNumber
}

/** The record's `dynamodb` object: the item change. */
@Serializable
data class DynamoDbStreamData(
    /** Epoch seconds, which AWS may send with a fraction (`1693997155.0`). */
    @SerialName("ApproximateCreationDateTime")
    val approximateCreationDateTime: InstantAsEpochSeconds? = null,
    @SerialName("Keys")
    val keys: DynamoDbAttributes,
    @SerialName("NewImage")
    val newImage: DynamoDbAttributes? = null,
    @SerialName("OldImage")
    val oldImage: DynamoDbAttributes? = null,
    @SerialName("SequenceNumber")
    val sequenceNumber: String,
    @SerialName("SizeBytes")
    val sizeBytes: Long,
    @SerialName("StreamViewType")
    val streamViewType: DynamoDbStreamViewType,
)

@Serializable
enum class DynamoDbEventName {
    INSERT,
    MODIFY,
    REMOVE,
}

@Serializable
enum class DynamoDbStreamViewType {
    KEYS_ONLY,
    NEW_IMAGE,
    NEW_AND_OLD_IMAGES,
    OLD_IMAGE,
}

/** A DynamoDB attribute value. Binary values arrive base64-encoded; [binary] and [binarySet] decode them. */
@Serializable
data class DynamoDbAttributeValue(
    @SerialName("S")
    val s: String? = null,
    @SerialName("N")
    val n: String? = null,
    /** Base64. */
    @SerialName("B")
    val b: String? = null,
    @SerialName("BOOL")
    val bool: Boolean? = null,
    @SerialName("SS")
    val ss: List<String>? = null,
    @SerialName("NS")
    val ns: List<String>? = null,
    /** Base64, each. */
    @SerialName("BS")
    val bs: List<String>? = null,
    @SerialName("M")
    val m: DynamoDbAttributes? = null,
    @SerialName("L")
    val l: List<DynamoDbAttributeValue>? = null,
    @SerialName("NULL")
    val nullValue: Boolean? = null,
) {
    val binary: ByteArray? get() = b?.let { Base64.decode(it) }

    val binarySet: List<ByteArray>? get() = bs?.map { Base64.decode(it) }
}

@Serializable
data class DynamoDbUserIdentity(
    val principalId: String,
    val type: String,
)
