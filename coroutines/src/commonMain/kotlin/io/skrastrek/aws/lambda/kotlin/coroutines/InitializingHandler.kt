package io.skrastrek.aws.lambda.kotlin.coroutines

/**
 * A handler with work to do before its first invocation, such as starting an application or opening clients.
 *
 * `LambdaNativeRuntime.init` calls [initialize] once, after building the handler and before asking for the first
 * event, so the work runs in Lambda's init phase: it does not count towards the first invocation's duration or
 * timeout. An exception it throws is reported as an init error.
 *
 * Lambda's managed Java runtime has no such hook, so an implementation must still work when [initialize] was never
 * called, by doing the work on its first invocation instead.
 */
interface InitializingHandler {
    suspend fun initialize()
}
