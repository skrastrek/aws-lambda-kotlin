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

The runtime logs an unhandled exception, and a failed `init`, through [kotlin-logging](https://github.com/oshai/kotlin-logging) under the logger name `RUNTIME_LOGGER_NAME`, with the request id as payload, so your logging setup decides the format. On Kotlin/Native, set `KotlinLoggingConfiguration.direct.appender` (and `formatter`) to choose it; the default appender prints to stderr. On the JVM, kotlin-logging goes through SLF4J: add an SLF4J provider such as logback, or these lines are dropped. Pass your own `onUnhandledException` to handle the exception differently.
