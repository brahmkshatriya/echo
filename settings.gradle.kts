pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    @Suppress("UnstableApiUsage")
    repositories {
        google()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "Echo"
include(":lib")
include(":test")
include(":host")
include(":core")
include(":client")
include(":exts:kmplayer-driver")
include(":exts:kmplayer-wasm")
include(":exts:offline")
include(":apps:android")
include(":apps:echo-core")
include(":apps:desktop")
include(":apps:ios")
include(":apps:web")
includeBuild("gradle-plugin")
includeBuild("build-logic")

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
