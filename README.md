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

The handler is an ordinary suspending handler, so it deploys like any other on every target. On `LambdaNativeRuntime` the application starts in Lambda's init phase, so its module's work (clients, secrets) costs no request time and an exception there is reported as an init error; on Lambda's managed Java runtime it starts on the first request. Routes reach the invocation via `call.lambdaContext` and the raw event via `call.attributes[ApiGatewayProxyV2EventKey]`. Response bodies that are valid UTF-8 go back as text, anything else as base64. WebSockets are not supported.

A REST API behind a custom domain includes the domain's base path mapping in the event's path (`/media/v1/events/1`). The REST handlers, `KtorApiGatewayProxyV1Handler` and `KtorApiGatewayProxyV1StreamHandler`, route the path relative to the API instead (`/events/1`), so routes match the API's own resources and OpenAPI document whatever domain or mapping serves them. They derive it from the matched resource and its path parameters; pass `stripBasePath = false` to route the event's path as it is.

### Response streaming

REST APIs can stream a response when the integration's response transfer mode is `STREAM`, and Lambda Function URLs when their invoke mode is `RESPONSE_STREAM`. `KtorApiGatewayProxyV1StreamHandler` (REST, payload 1.0) and `KtorFunctionUrlStreamHandler` (Function URL, payload 2.0) send the status and headers as soon as a route starts its body, then each chunk the route flushes:

```kotlin
class Handler : KtorApiGatewayProxyV1StreamHandler({
    install(SSE)
    routing {
        sse("/events") {
            repeat(6) {
                send(ServerSentEvent("this is SSE #$it"))
                delay(1000)
            }
        }
    }
})

fun main() = LambdaNativeRuntime.init { LambdaNativeRuntime.StreamResponse(Handler()) }.start()
```

The body passes through as raw bytes, never base64, so any format streams: Ktor's [SSE plugin](https://ktor.io/docs/server-server-sent-events.html), NDJSON or other chunks from `respondBytesWriter` with a `flush()` after each, and binary files from `respondBytes`, `respondFile` or `respond(ByteReadChannel)`. It needs `LambdaNativeRuntime.StreamResponse`: Lambda's managed Java runtime cannot stream. A route that fails after its body has started cannot change the status, so the client sees a truncated body.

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

If the handler implements `InitializingHandler`, as the Ktor handlers do, `init` then calls its `initialize`, so that work runs in Lambda's init phase rather than in the first invocation.

`init` reports an exception thrown while building or initialising the handler to the Runtime API's init error endpoint, so Lambda records its type and message instead of `Runtime.ExitError`.

Deploy the resulting `bootstrap.kexe` as `bootstrap` on the `provided.al2023` runtime.


A handler that throws, an `Error` such as `NotImplementedError` included, is passed to `onUnhandledException` and reported to the Runtime API's invocation error endpoint. The runtime sets each invocation's X-Ray trace header for tracing SDKs: `_X_AMZN_TRACE_ID` on Kotlin/Native, the `com.amazonaws.xray.traceHeader` system property on the JVM.

### Logging

The runtime logs an unhandled exception, and a failed `init`, through [kotlin-logging](https://github.com/oshai/kotlin-logging) under the logger name `RUNTIME_LOGGER_NAME`. Pass your own `onUnhandledException` to handle the exception differently.

On Kotlin/Native, `LambdaNativeRuntime.init` installs its `logging` before it runs `create`, so every line, the runtime's own included, uses it. The default, `LambdaLogging.fromEnvironment()`, follows the log format Lambda sets in `AWS_LAMBDA_LOG_FORMAT` from the function's logging configuration (`logging_config { log_format = … }`):

- **JSON:** one JSON object per line, at the function's application log level, which Lambda can filter by level:

  ```json
  {"timestamp":"2026-12-02T08:15:30.123Z","level":"INFO","message":"…","logger":"…","requestId":"…"}
  ```

- **Text:** the layout of Lambda's managed runtimes, `timestamp<TAB>requestId<TAB>LEVEL<TAB>message`, then the other fields as `key=value`. A stack trace stays in the same log event.

Pass another `logging` to choose: `LambdaLogging.Json` or `LambdaLogging.Text` whatever the format, `LambdaLogging.appender(myAppender)` for your own appender at the function's log level, or any `LambdaLogging { … }` that configures kotlin-logging.

```kotlin
fun main() = LambdaNativeRuntime.init(logging = LambdaLogging.appender(MyAppender)) { LambdaNativeRuntime.BufferedResponse(MyHandler()) }.start()
```

**Fields.** Each invocation runs with `requestId` in the log context, on Kotlin/Native and through the JVM's managed-runtime entry points alike. Add your own with `withLambdaLogContext`, or to one line with a kotlin-logging event's `payload`; in JSON each is a top-level key. `timestamp`, `level`, `message`, `logger`, `thread` and `error` cannot be replaced.

In a coroutine, use `withLambdaLogContext` wherever you would use `withContext`. It switches the same way and carries the context, plus any fields you add, to every thread the block and its child coroutines run on:

```kotlin
withLambdaLogContext(Dispatchers.IO, "orderId" to order.id) {
    logger.info { "storing" }   // requestId and orderId, on any IO thread
    store(order)
}
```

Outside coroutines, `withLambdaLogContext("orderId" to id) { … }` adds fields for a block on the current thread.

On the JVM the context is SLF4J's MDC: every SLF4J encoder renders it, and a plain `withContext` keeps it too, as `MDCContext` carries it. On Kotlin/Native, whose coroutines have no per-thread hook, the dispatcher is wrapped to install the context each time a coroutine resumes, so switch with `withLambdaLogContext` rather than `withContext`.

On the JVM, kotlin-logging goes through SLF4J: add an SLF4J provider such as logback, or these lines and the context are dropped. To write the same JSON line there, build a `LambdaLogLine` from `core` in your encoder and `encode()` it.
