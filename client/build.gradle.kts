plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinxSerialization)

    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeNative)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeHotReload)

    alias(libs.plugins.androidKMPLibrary)
    id("dev.brahmkshatriya.nanowasm.host")
    id("dev.brahmkshatriya.echo.bundled-extensions")
}

group = property("GROUP").toString()
version = providers.gradleProperty("VERSION")
    .orElse(providers.environmentVariable("ECHO_APP_VERSION"))
    .orElse("0.1.0")
    .get()

nanowasmHost {
    bundleComposeRuntime(projects.host, "files/wasm")
}

echoBundledExtensions {
    include(projects.exts.offline)
    include(projects.exts.kmplayerWasm)
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
        freeCompilerArgs.addAll(
            listOf(
                "ExperimentalMaterial3Api",
                "ExperimentalMaterial3ExpressiveApi",
            ).map { "-opt-in=androidx.compose.material3.$it" }
        )
    }

    desktopNative()
    iosArm64()

    wasmJs {
        browser()
    }

    android {
        androidResources.enable = true
        withHostTest {}
    }

    sourceSets {
        commonMain.dependencies {
            api(projects.core)
            api(libs.bundles.webview)

            api(libs.bundles.compose)
            api(libs.androidx.navigation)
            api(libs.bundles.lifecycle)

            api(libs.materialKolor)
            api(libs.bundles.landscapist)
            api(libs.kmpalette)
            api(libs.hypnoticcanvas)
        }

        androidMain.dependencies {
            api(libs.androidx.activity.compose)
        }

        desktopNativeMain.dependencies {
            api(libs.compose.native.desktop)
            api(libs.ktui)
        }

        matching { it.name == "skiaTargetMain" }.configureEach {
            dependencies {
                implementation(libs.skiko.ganesh)
            }
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "echo.client.generated.resources"
    generateResClass = always
}
