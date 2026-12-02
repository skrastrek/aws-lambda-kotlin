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
            api(project(":coroutines"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlin.logging)
        }
        nativeMain.dependencies {
            implementation(libs.ktor.client.cio)
            implementation(libs.ktor.network)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
        nativeTest.dependencies {
            implementation(libs.ktor.server.cio)
        }
    }
}
