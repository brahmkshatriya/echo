import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.androidKMPLibrary)
    `maven-publish`
}

kotlin {
    jvm()
    linuxX64()
    linuxArm64()
    mingwX64()
    macosArm64()
    iosArm64()
    iosSimulatorArm64()

    wasmJs { browser() }

    @OptIn(ExperimentalWasmDsl::class)
    wasmWasi { wasmtime() }

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.core)
            api(libs.kotlinx.serialization.cbor)
            api(libs.kotlinx.serialization.json)
            api(libs.kotlinx.datetime)
            api(libs.bundles.ktor.client)
        }

        named("wasmWasiMain") {
            dependencies {
                compileOnly(libs.nanowasm.guest.runtime)
                compileOnly(libs.ktorwasi.client.wasi)
            }
        }
    }
}
