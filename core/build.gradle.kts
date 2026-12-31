plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.androidKMPLibrary)
}

group = property("GROUP").toString()
version = providers.gradleProperty("VERSION")
    .orElse(providers.environmentVariable("ECHO_APP_VERSION"))
    .orElse("0.1.0")
    .get()

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    linuxX64()
    linuxArm64()
    mingwX64()
    macosArm64()
    iosArm64()

    wasmJs {
        browser()
    }

    android {}

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            api(projects.host)
            api(libs.compose.runtime)
            api(libs.bundles.playback)
            api(libs.knetworkquality)
            api(libs.webview.core)
            api(libs.bundles.parsing)
            implementation(libs.kotlinx.io.core)
        }

        val desktopNativeMain = create("desktopNativeMain") {
            dependsOn(nativeMain.get())
            dependencies {
                implementation(libs.nanowasm.worker)
                implementation(libs.ktor.network)
                implementation(libs.link.opener)
            }
        }

        linuxMain {
            dependsOn(desktopNativeMain)
        }

        mingwX64Main {
            dependsOn(desktopNativeMain)
        }

        macosMain {
            dependsOn(desktopNativeMain)
        }

        androidMain.dependencies {
            implementation(libs.link.opener)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
