plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.androidKMPLibrary)
    alias(libs.plugins.wasmtimeHost)
    `maven-publish`
}

wasmtimeHost {
    contractInterface.set("dev.brahmkshatriya.echo.protocol.EchoWasmBridge")
    runtimeDependencies {
        add(projects.lib)
        add(libs.kotlinx.serialization.json)
        add(libs.ktorwasi.client.wasi)
        add(libs.ktorwasi.network)
    }
    bundleJvmRuntime("echo/wasmtime/runtime")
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
            api(libs.wasmtime.lib)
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
        }

        jvmMain {
            dependsOn(jvmAndroidMain)
            dependencies {
                implementation(libs.ktor.client.okhttp)
            }
        }

        androidMain {
            dependsOn(jvmAndroidMain)
            dependencies {
                implementation(libs.ktor.client.okhttp)
            }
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
