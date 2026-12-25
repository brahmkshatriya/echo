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

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            api(projects.lib)
        }

        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }

        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }

        linuxMain.dependencies {
            implementation(libs.ktor.client.curl)
        }

        mingwX64Main.dependencies {
            implementation(libs.ktor.client.winhttp)
        }

        appleMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }

        wasmJsMain.dependencies {
            implementation(libs.ktor.client.js)
        }

        named("wasmWasiMain") {
            dependencies {
                implementation(libs.ktorwasi.client.wasi)
            }
        }
    }
}
