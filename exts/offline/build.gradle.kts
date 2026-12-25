import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinxSerialization)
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
        freeCompilerArgs.addAll(
            listOf(
                "ExperimentalMaterial3Api",
                "ExperimentalMaterial3ExpressiveApi",
            ).map { "-opt-in=androidx.compose.material3.$it" },
        )
    }

    desktopNative()
    iosArm64()

    @OptIn(ExperimentalWasmDsl::class)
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
            api(libs.kmpstorage.db)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${libs.versions.kotlinxCoroutines.get()}")
        }

        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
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
    packageOfResClass = "echo.offline.generated.resources"
    generateResClass = always
}
