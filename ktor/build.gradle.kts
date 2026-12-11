plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":events-coroutines"))
            api(libs.ktor.server.core)
            implementation(libs.kotlinx.serialization.json.io)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.server.sse)
        }
    }
}
