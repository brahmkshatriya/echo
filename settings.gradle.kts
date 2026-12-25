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
include(":client")
include(":exts:kmplayer")
include(":exts:offline")
include(":apps:android")
include(":apps:desktop")
include(":apps:ios")
include(":apps:web")
includeBuild("gradle-plugin")

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
