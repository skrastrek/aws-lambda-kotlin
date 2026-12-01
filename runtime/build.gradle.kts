plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":coroutines"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlin.logging)
        }
        // kotlin-logging's JVM artifact declares no SLF4J dependency, and fails at the first log call without it.
        jvmMain.dependencies {
            implementation(libs.slf4j.api)
        }
        nativeMain.dependencies {
            implementation(libs.ktor.client.cio)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
        nativeTest.dependencies {
            implementation(libs.ktor.server.cio)
        }
    }
}
