package io.skrastrek.aws.lambda.kotlin.events.coroutines

import io.skrastrek.aws.lambda.kotlin.coroutines.SuspendingRequestHandler
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayAuthorizerSimpleResult
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayAuthorizerV1Event
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayAuthorizerV1Result
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayAuthorizerV1Serializers
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayAuthorizerV2Event
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayAuthorizerV2Serializers
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV1Event
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV1Result
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV1Serializers
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV2Event
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV2Result
import io.skrastrek.aws.lambda.kotlin.events.ApiGatewayProxyV2Serializers
import io.skrastrek.aws.lambda.kotlin.events.BatchEventResponse
import io.skrastrek.aws.lambda.kotlin.events.DynamoDbEvent
import io.skrastrek.aws.lambda.kotlin.events.DynamoDbEventSerializers
import io.skrastrek.aws.lambda.kotlin.events.SqsEvent
import io.skrastrek.aws.lambda.kotlin.events.SqsEventSerializers

// Suspending counterparts to the blocking `…RequestHandler` interfaces in the events module.
// Each takes its serializers from the event's `…Serializers` interface, shared with the blocking one.

interface ApiGatewayAuthorizerV1SuspendingRequestHandler :
    SuspendingRequestHandler<ApiGatewayAuthorizerV1Event, ApiGatewayAuthorizerV1Result>,
    ApiGatewayAuthorizerV1Serializers

interface ApiGatewayAuthorizerV2SuspendingRequestHandler :
    SuspendingRequestHandler<ApiGatewayAuthorizerV2Event, ApiGatewayAuthorizerSimpleResult>,
    ApiGatewayAuthorizerV2Serializers

interface ApiGatewayProxyV1SuspendingRequestHandler :
    SuspendingRequestHandler<ApiGatewayProxyV1Event, ApiGatewayProxyV1Result>,
    ApiGatewayProxyV1Serializers

interface ApiGatewayProxyV2SuspendingRequestHandler :
    SuspendingRequestHandler<ApiGatewayProxyV2Event, ApiGatewayProxyV2Result>,
    ApiGatewayProxyV2Serializers

interface DynamoDbEventSuspendingRequestHandler :
    SuspendingRequestHandler<DynamoDbEvent, BatchEventResponse>,
    DynamoDbEventSerializers

interface SqsEventSuspendingRequestHandler :
    SuspendingRequestHandler<SqsEvent, BatchEventResponse>,
    SqsEventSerializers
