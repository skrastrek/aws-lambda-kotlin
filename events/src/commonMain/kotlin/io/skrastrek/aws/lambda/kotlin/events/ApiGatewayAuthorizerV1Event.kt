package io.skrastrek.aws.lambda.kotlin.events

import io.skrastrek.aws.lambda.kotlin.core.HandlerSerializers
import io.skrastrek.aws.lambda.kotlin.core.RequestHandler
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The REST API Lambda authorizer input, https://docs.aws.amazon.com/apigateway/latest/developerguide/api-gateway-lambda-authorizer-input.html.
 * One shape per `type`, as aws-lambda-go, Powertools and DefinitelyTyped model it.
 */

interface ApiGatewayAuthorizerV1Serializers : HandlerSerializers<ApiGatewayAuthorizerV1Event, ApiGatewayAuthorizerV1Result> {
    override val deserializer get() = ApiGatewayAuthorizerV1Event.serializer()
    override val serializer get() = ApiGatewayAuthorizerV1Result.serializer()
}

interface ApiGatewayAuthorizerV1RequestHandler :
    RequestHandler<ApiGatewayAuthorizerV1Event, ApiGatewayAuthorizerV1Result>,
    ApiGatewayAuthorizerV1Serializers

/**
 * A REST API Lambda authorizer event, decoded by its `type`: [Token] for a TOKEN authorizer, [Request] for a REQUEST
 * authorizer. The two carry different fields; a TOKEN event has only the token and the method ARN.
 */
@Serializable
sealed interface ApiGatewayAuthorizerV1Event {
    val methodArn: String

    @Serializable
    @SerialName("TOKEN")
    data class Token(
        override val methodArn: String,
        val authorizationToken: String,
    ) : ApiGatewayAuthorizerV1Event

    @Serializable
    @SerialName("REQUEST")
    data class Request(
        override val methodArn: String,
        val resource: String,
        val path: String,
        val httpMethod: String,
        val headers: Map<String, String> = emptyMap(),
        val multiValueHeaders: Map<String, List<String>> = emptyMap(),
        val queryStringParameters: Map<String, String> = emptyMap(),
        val multiValueQueryStringParameters: Map<String, List<String>> = emptyMap(),
        val pathParameters: Map<String, String> = emptyMap(),
        val stageVariables: Map<String, String> = emptyMap(),
        val requestContext: RequestContext,
    ) : ApiGatewayAuthorizerV1Event

    @Serializable
    data class RequestContext(
        val path: String,
        val accountId: String,
        val resourceId: String,
        val stage: String,
        val requestId: String,
        val identity: Identity,
        val resourcePath: String,
        val httpMethod: String,
        val apiId: String,
    )

    @Serializable
    data class Identity(
        val apiKey: String? = null,
        val sourceIp: String,
    )
}
