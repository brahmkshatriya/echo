import dev.brahmkshatriya.echo.buildlogic.registerPackageEchoRuntimeTask

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.androidKMPLibrary)
    id("dev.brahmkshatriya.nanowasm.host")
    `maven-publish`
}

nanowasmHost {
    contractInterface.set("dev.brahmkshatriya.echo.protocol.EchoWasmBridge")
    runtimeDependencies {
        add(projects.lib)
        add(libs.kotlinx.serialization.json)
        add(libs.kotlinx.datetime)
        add(libs.kotlinx.datetime.zoneinfo)
        add(libs.ktorwasi.client.wasi)
        add(libs.ktorwasi.network)
    }
    bundleJvmRuntime("echo/nanowasm/runtime")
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

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            api(projects.lib)
            api(libs.kmpstorage)
            api(libs.kmpstorage.db)
            api(libs.nanowasm.lib)
            implementation(libs.kotlinx.io.core)
        }

        val socketMain = create("socketMain") {
            dependsOn(commonMain.get())
            dependencies {
                implementation(libs.ktor.network)
            }
        }

        val jvmAndroidMain = create("jvmAndroidMain") {
            dependsOn(socketMain)
            dependencies {
                implementation(libs.ktor.client.okhttp)
            }
        }

        jvmMain {
            dependsOn(jvmAndroidMain)
        }

        androidMain {
            dependsOn(jvmAndroidMain)
        }

        nativeMain {
            dependsOn(socketMain)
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

        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

registerPackageEchoRuntimeTask()
