plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        // MDC, the JVM log context, keeps nothing without an SLF4J provider that supports it (slf4j-simple does not).
        jvmTest.dependencies {
            implementation(libs.logback.classic)
        }
        commonMain.dependencies {
            api(libs.kotlinx.io.core)
            // api: HandlerSerializers exposes Json and the serialization strategies.
            api(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.serialization.json.io)
        }
        jvmMain.dependencies {
            api(libs.aws.lambda.java.core)
            // api: on the JVM, LambdaLogContext is SLF4J's MDC.
            api(libs.slf4j.api)
        }
    }
}
