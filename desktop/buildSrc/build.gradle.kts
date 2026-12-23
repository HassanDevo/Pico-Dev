plugins {
    `kotlin-dsl`
}

repositories {
    gradlePluginPortal()
    mavenCentral()
}

kotlin.sourceSets.named("main") {
    kotlin.srcDir("../../buildSrc/src/main/kotlin")
    kotlin.include("ai/picodev/build/GenerateStringsTask.kt", "ai/picodev/build/StrictJson.kt",
        "ai/picodev/build/ReleaseConfig.kt")
}
