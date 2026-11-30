plugins {
    id("kmp-library-js")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":events-coroutines"))
            api(libs.ktor.server.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
