pluginManagement {
    includeBuild("build-logic")
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "aws-lambda-kotlin"

include(
    "core",
    "coroutines",
    "durable",
    "events",
    "events-coroutines",
    "ktor",
    "runtime",
)
