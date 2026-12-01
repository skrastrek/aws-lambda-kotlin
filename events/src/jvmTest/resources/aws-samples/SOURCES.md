# Sources (files copied byte-for-byte, unmodified)

Commits:
- aws/aws-lambda-go @ 41118539f90fa1989458560031d82a16b3686722
- aws-powertools/powertools-lambda-typescript @ e4b32be4e84566323a74afc314c693bb40207ab5
- aws-powertools/powertools-lambda-python @ 0bbc252e8bebba15057e3a7e9dff73fb6e6725ec

Base URLs:
- GO  = https://raw.githubusercontent.com/aws/aws-lambda-go/41118539f90fa1989458560031d82a16b3686722/events/testdata/
- PTS = https://raw.githubusercontent.com/aws-powertools/powertools-lambda-typescript/e4b32be4e84566323a74afc314c693bb40207ab5/packages/parser/tests/events/
- PPY = https://raw.githubusercontent.com/aws-powertools/powertools-lambda-python/0bbc252e8bebba15057e3a7e9dff73fb6e6725ec/tests/events/

| file | source | notes |
|---|---|---|
| sqs-event.go.json | GO sqs-event.json | timestamps are ms epoch as JSON strings |
| http-api-v2-iam.powertools-ts.json | PTS apigw-http/iam-auth.json | observed payload (PR #2665 / issue #2624); `cognitoIdentity: null`, `principalOrgId: null` |
| http-api-v2-iam-cognito.go.json | GO apigw-v2-request-iam.json | `cognitoIdentity` populated (amr/identityId/identityPoolId) |
| function-url-iam.powertools-ts.json | PTS lambda/iam-auth.json | AWS-docs example; `cognitoIdentity: null`, `principalOrgId: null` |
| dynamodb-stream-b-bs.go.json | GO dynamodb-event.json | `B` = base64 string, `BS` = list of base64 strings; integer ApproximateCreationDateTime |
| dynamodb-stream-fractional-time.powertools-py.json | PPY dynamoStreamEvent.json | `ApproximateCreationDateTime: 1693997155.0` (float) |
| rest-authorizer-token.powertools-ts.json | PTS apigw-rest/authorizer-token.json | observed payload (#2624) |
| rest-authorizer-token.go.json | GO apigw-custom-auth-request.json | |
| rest-authorizer-request.powertools-ts.json | PTS apigw-rest/authorizer-request.json | observed payload (#2624); no authorizationToken/identitySource |
| rest-authorizer-request.go.json | GO apigw-custom-auth-request-type-request.json | |
| http-api-v2-authorizer.powertools-ts.json | PTS apigw-http/authorizer-request.json | observed payload (#2624); has identitySource |
| http-api-v2-authorizer.go.json | GO apigw-v2-custom-authorizer-v2-request.json | has identitySource |
| http-api-authorizer-payload-v1.go.json | GO apigw-v2-custom-authorizer-v1-request.json | HTTP API authorizer, payload format 1.0: identitySource is a comma-joined STRING, plus authorizationToken |

No unmodified fixture WITHOUT identitySource exists in any of these libraries. The evidence for null is
powertools-lambda-typescript issue #3483 and powertools-lambda-python #5879/#5880, which test it by setting
`identitySource = None` on a copy of the fixture.
