# aws-lambda-kotlin
Kotlin Multiplatform library for AWS Lambda. Targets: `jvm`, `linuxX64`, `linuxArm64`.

## Ktor

The `ktor` module serves API Gateway proxy events with a Ktor application, in-process and without sockets:

```kotlin
fun Application.module() {
    routing {
        get("/hello/{name}") { call.respondText("Hello ${call.parameters["name"]}") }
    }
}

// HTTP API (payload 2.0); use KtorApiGatewayProxyV1Handler for REST APIs (payload 1.0).
class Handler : KtorApiGatewayProxyV2Handler(Application::module)
```

The handler is an ordinary suspending handler, so it deploys like any other on every target. Routes reach the invocation via `call.lambdaContext` and the raw event via `call.attributes[ApiGatewayProxyV2EventKey]`. Response bodies that are valid UTF-8 go back as text, anything else as base64. WebSockets and streaming responses are not supported.

## Kotlin/Native

Build a Linux executable and start the custom runtime from `main`:

```kotlin
// build.gradle.kts
kotlin {
    linuxArm64 {
        binaries.executable {
            entryPoint = "com.example.main"
            baseName = "bootstrap"
            // platform.posix links libcrypt.so.1, which the provided.al2023 runtime lacks.
            linkerOpts("-Wl,--as-needed")
        }
    }
}
```

```kotlin
fun main() = LambdaNativeRuntime.init { LambdaNativeRuntime.BufferedResponse(MyHandler()) }.start()
```

`init` reports an exception thrown while building the handler to the Runtime API's init error endpoint, so Lambda records its type and message instead of `Runtime.ExitError`.

Deploy the resulting `bootstrap.kexe` as `bootstrap` on the `provided.al2023` runtime.


A handler that throws, an `Error` such as `NotImplementedError` included, is passed to `onUnhandledException` and reported to the Runtime API's invocation error endpoint. The runtime sets each invocation's X-Ray trace header for tracing SDKs: `_X_AMZN_TRACE_ID` on Kotlin/Native, the `com.amazonaws.xray.traceHeader` system property on the JVM.

### Logging

The runtime logs an unhandled exception, and a failed `init`, through [kotlin-logging](https://github.com/oshai/kotlin-logging) under the logger name `RUNTIME_LOGGER_NAME`. Pass your own `onUnhandledException` to handle the exception differently.

When the function's log format is JSON (`logging_config { log_format = "JSON" }`), `LambdaNativeRuntime.init` installs `LambdaJsonAppender` on Kotlin/Native before it runs `create`, at the function's application log level. Every line, the runtime's own included, is then one JSON object Lambda can filter by level:

```json
{"timestamp":"2026-12-02T08:15:30.123Z","level":"INFO","message":"…","logger":"…","requestId":"…"}
```

- **Add fields** with `withLambdaLogContext("tenant" to id) { … }` or a kotlin-logging event's `payload`; each becomes a top-level key. The runtime adds `requestId` for each invocation. The context is per thread: capture `LambdaLogContext.current()` before switching dispatcher and pass it to `withLambdaLogContext` on the other side (a blocking handler's IO thread gets it already). `timestamp`, `level`, `message`, `logger`, `thread` and `error` cannot be replaced.
- **Write the same line from your own encoder**, such as a logback encoder for JVM tests, with `lambdaJsonLine` from `core`.
- **Use your own format** by passing `installJsonLogging = false` to `init` and configuring kotlin-logging yourself (`KotlinLoggingConfiguration.direct.appender` on Kotlin/Native).

On the JVM, kotlin-logging goes through SLF4J: add an SLF4J provider such as logback, or these lines are dropped.
