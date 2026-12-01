package io.skrastrek.aws.lambda.kotlin.events

import io.skrastrek.aws.lambda.kotlin.core.defaultJson
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * Real payloads, copied unmodified from aws-lambda-go and Powertools for AWS Lambda (see aws-samples/SOURCES.md), and
 * decoded with the values they carry asserted.
 */
class AwsSampleEventsTest {
    private inline fun <reified T> sample(name: String): T = defaultJson.decodeFromResource("aws-samples/$name")

    @Test
    fun `SQS timestamps are epoch milliseconds sent as strings`() {
        val attributes = sample<SqsEvent>("sqs-event.go.json").records.first().attributes

        assertEquals(Instant.parse("2018-03-09T18:53:45.029Z"), attributes.sentTimestamp)
        assertEquals(Instant.parse("2018-03-09T18:53:54.884Z"), attributes.approximateFirstReceiveTimestamp)
    }

    @Test
    fun `HTTP API IAM auth from a caller that is not a Cognito identity`() {
        val iam = sample<ApiGatewayProxyV2Event>("http-api-v2-iam.powertools-ts.json").requestContext.authorizer?.iam

        assertEquals("arn:aws:sts::123456789012:assumed-role/Admin/aamorosi", iam?.userArn)
        assertNull(iam?.cognitoIdentity)
        assertNull(iam?.principalOrgId)
    }

    @Test
    fun `HTTP API IAM auth from a Cognito identity`() {
        val iam = sample<ApiGatewayProxyV2Event>("http-api-v2-iam-cognito.go.json").requestContext.authorizer?.iam

        assertEquals(listOf("foo"), iam?.cognitoIdentity?.amr)
        assertEquals("us-east-1:4f291106-8703-466b-8f2b-3ecee1ca56ce", iam?.cognitoIdentity?.identityPoolId)
        assertEquals("AwsOrgId", iam?.principalOrgId)
    }

    @Test
    fun `Function URL IAM auth, with the Cognito fields null`() {
        // aws-lambda-go's Function URL sample omits routeKey and stage, which Powertools (Python, TypeScript) and AWS's
        // docs show Function URLs send as "$default"; it is not used here.
        val iam = sample<ApiGatewayProxyV2Event>("function-url-iam.powertools-ts.json").requestContext.authorizer?.iam

        assertEquals("arn:aws:iam::111122223333:user/example-user", iam?.userArn)
        assertNull(iam?.cognitoIdentity)
        assertNull(iam?.principalOrgId)
    }

    @Test
    fun `DynamoDB binary attributes are base64 strings`() {
        val image = sample<DynamoDbEvent>("dynamodb-stream-b-bs.go.json").records.first().dynamoDb.newImage!!

        assertEquals("AAEqQQ==", image.getValue("asdf1").b)
        assertContentEquals(byteArrayOf(0, 1, 42, 65), image.getValue("asdf1").binary)
        assertEquals(listOf("AAEqQQ==", "QSoBAA=="), image.getValue("asdf2").bs)
        assertContentEquals(byteArrayOf(65, 42, 1, 0), image.getValue("asdf2").binarySet?.get(1))
    }

    @Test
    fun `DynamoDB creation time is epoch seconds, whole or fractional`() {
        val whole = sample<DynamoDbEvent>("dynamodb-stream-b-bs.go.json").records.first().dynamoDb
        val fractional = sample<DynamoDbEvent>("dynamodb-stream-fractional-time.powertools-py.json").records.first().dynamoDb

        assertEquals(Instant.parse("2016-12-02T01:27:00Z"), whole.approximateCreationDateTime)
        assertEquals(Instant.fromEpochSeconds(1693997155), fractional.approximateCreationDateTime)
    }

    @Test
    fun `REST TOKEN authorizer events`() {
        val observed =
            assertIs<ApiGatewayAuthorizerV1Event.Token>(sample<ApiGatewayAuthorizerV1Event>("rest-authorizer-token.powertools-ts.json"))
        val docs = assertIs<ApiGatewayAuthorizerV1Event.Token>(sample<ApiGatewayAuthorizerV1Event>("rest-authorizer-token.go.json"))

        assertEquals("Bearer foo", observed.authorizationToken)
        assertEquals("arn:aws:execute-api:eu-west-1:123456789012:puhdx84jy9/prod/POST/lambda-token", observed.methodArn)
        assertEquals("allow", docs.authorizationToken)
    }

    @Test
    fun `REST REQUEST authorizer events`() {
        for (name in listOf("rest-authorizer-request.powertools-ts.json", "rest-authorizer-request.go.json")) {
            val event = assertIs<ApiGatewayAuthorizerV1Event.Request>(sample<ApiGatewayAuthorizerV1Event>(name), name)

            assertEquals(event.requestContext.httpMethod, event.httpMethod, name)
        }
    }

    @Test
    fun `HTTP API authorizer identity source, present or null`() {
        assertEquals(listOf("Bearer foo"), sample<ApiGatewayAuthorizerV2Event>("http-api-v2-authorizer.powertools-ts.json").identitySource)
        assertEquals(listOf("user1", "123"), sample<ApiGatewayAuthorizerV2Event>("http-api-v2-authorizer.go.json").identitySource)

        // No library has an unmodified sample without one; both Powertools projects test it by nulling the field.
        val sample = sample<JsonObject>("http-api-v2-authorizer.go.json")
        val withoutSource =
            defaultJson.decodeFromJsonElement(
                ApiGatewayAuthorizerV2Event.serializer(),
                JsonObject(sample + ("identitySource" to JsonNull)),
            )
        assertNull(withoutSource.identitySource)
    }
}
