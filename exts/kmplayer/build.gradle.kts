plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeNative)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.androidKMPLibrary)
}

group = property("GROUP").toString() + ".extensions"
version = property("VERSION").toString()

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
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
        val nativeMain = create("nativeMain") {
            dependsOn(commonMain.get())
        }

        commonMain.dependencies {
            implementation(projects.client)
            implementation(libs.bundles.compose)
            implementation(libs.bundles.kmplayer)
        }

        desktopNativeMain {
            dependsOn(nativeMain)
            dependencies {
                implementation(libs.compose.native.desktop)
            }
        }

        iosArm64Main {
            dependsOn(nativeMain)
        }

        create("appleMain") {
            dependsOn(nativeMain)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "echo.kmplayer.generated.resources"
    generateResClass = always
}
