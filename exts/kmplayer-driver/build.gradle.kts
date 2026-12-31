import dev.brahmkshatriya.echo.gradle.registerEchoAndroidDriverDexTask
import org.jetbrains.kotlin.gradle.plugin.mpp.Executable
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.konan.target.Family

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.androidKMPLibrary)
}

group = property("GROUP").toString() + ".extensions"
version = property("VERSION").toString()

kotlin {
    macosArm64 {
        binaries.executable {
            entryPoint = "dev.brahmkshatriya.echo.extensions.kmplayer.driver.main"
        }
    }
    iosArm64()

    android {
        namespace = "dev.brahmkshatriya.echo.extensions.kmplayer.driver"
    }

    targets.withType(KotlinNativeTarget::class.java).configureEach {
        binaries.withType(Executable::class.java).configureEach {
            baseName = "kmplayer-driver"
            if (buildType == NativeBuildType.RELEASE && konanTarget.family == Family.OSX) {
                freeCompilerArgs += listOf("-Xbinary=smallBinary=true", "-Xbinary=pagedAllocator=false")
                linkerOpts("-dead_strip", "-x")
            }
        }
    }

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kmplayer.core)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.cbor)
            implementation(libs.kotlinx.io.core)
        }

        val desktopMain = create("desktopMain") {
            dependsOn(nativeMain.get())
        }

        nativeMain.dependencies {
            implementation(libs.ktor.network)
            implementation(libs.ktor.client.core)
        }

        appleMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }

        macosMain {
            dependsOn(desktopMain)
        }

        androidMain.dependencies {
            compileOnly(projects.host)
            implementation(libs.kotlinx.coroutines.android)
        }

        iosMain.dependencies {
            implementation(projects.host)
        }
    }
}

apply(from = "native-driver.gradle.kts")

registerEchoAndroidDriverDexTask(
    entryClass = "dev.brahmkshatriya.echo.extensions.kmplayer.driver.KmPlayerAndroidDriver",
    repackagePackage = "dev.brahmkshatriya.echo.drv.kmplayer",
    minSdk = libs.versions.minSdk.get().toInt(),
    compileSdk = libs.versions.compileSdk.get().substringBefore('.').toInt(),
    outputFileName = "kmplayer-driver.jar",
    extraProguardRules = listOf(
        "-dontwarn java.lang.management.**",
        "-dontwarn javax.naming.**",
        "-dontwarn org.bouncycastle.**",
        "-dontwarn org.conscrypt.**",
        "-dontwarn org.openjsse.**",
        "-dontwarn com.android.org.conscrypt.**",
        "-dontwarn org.codehaus.mojo.**",
    ),
)
