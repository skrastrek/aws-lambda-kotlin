plugins {
    id("kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.io.core)
            // api: HandlerSerializers exposes Json and the serialization strategies.
            api(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.serialization.json.io)
        }
        jvmMain.dependencies {
            api(libs.aws.lambda.java.core)
        }
    }
}
