plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinxSerialization)

    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeNative)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeHotReload)

    alias(libs.plugins.androidKMPLibrary)
    alias(libs.plugins.wasmtimeHost)
    `maven-publish`
}

group = property("GROUP").toString()
version = providers.gradleProperty("VERSION")
    .orElse(providers.environmentVariable("ECHO_APP_VERSION"))
    .orElse("0.1.0")
    .get()

wasmtimeHost {
    bundleComposeRuntime(projects.host, "files/wasm")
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
    }

    sourceSets {
        commonMain.dependencies {
            api(projects.host)
            api(libs.runtime.loader)
            api(libs.bundles.playback)
            api(libs.knetworkquality)
            api(libs.bundles.webview)
            api(libs.bundles.parsing)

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
            implementation(libs.link.opener)
        }

        desktopNativeMain.dependencies {
            api(libs.compose.native.desktop)
            implementation(libs.wasmtime.worker)
            implementation(libs.ktor.network)
            implementation(libs.link.opener)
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
