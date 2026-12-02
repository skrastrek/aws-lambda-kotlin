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
            api(project(":core"))
            api(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.serialization.json.io)
        }
        // api: MDC is the JVM log context, and MDCContext is how a coroutine carries it.
        jvmMain.dependencies {
            api(libs.kotlinx.coroutines.slf4j)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
