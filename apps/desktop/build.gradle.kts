import dev.brahmkshatriya.echo.buildlogic.configureEchoDesktopCorePackaging
import dev.brahmkshatriya.echo.buildlogic.configureEchoDesktopReleaseBinary
import dev.brahmkshatriya.echo.buildlogic.findLinuxArm64Libgcc
import org.jetbrains.kotlin.gradle.plugin.mpp.Executable
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.konan.target.Family
import org.jetbrains.kotlin.konan.target.KonanTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeNative)
    alias(libs.plugins.composeCompiler)
}

group = property("GROUP").toString()
version = property("VERSION").toString()

val appBinaryName = "echoapp"
val coreBinaryName = "echo-core"

kotlin {
    desktopNative {
        binaries.executable {
            entryPoint = "dev.brahmkshatriya.echo.main"
        }
    }

    targets.withType(KotlinNativeTarget::class.java).configureEach {
        binaries.withType(Executable::class.java).configureEach {
            baseName = appBinaryName
            if (konanTarget.family == Family.LINUX) {
                linkerOpts("-lEGL")
                if (konanTarget == KonanTarget.LINUX_ARM64) {
                    findLinuxArm64Libgcc()?.let { linkerOpts(it) }
                }
            } else if (konanTarget.family == Family.OSX) {
                linkerOpts("-lSDL3")
            }
            configureEchoDesktopReleaseBinary(this)
        }
    }

    sourceSets {
        desktopNativeMain.dependencies {
            implementation(projects.client)
            implementation(libs.compose.native.desktop)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.network)
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "echo.desktop.generated.resources"
    generateResClass = always
}

composeNativeApplication {
    applicationName.set("Echo")
    packageName.set("dev.brahmkshatriya.echo")
    binaryName.set(appBinaryName)
    executableName.set(appBinaryName)
    description.set("Music, but better")
    categories.set(listOf("AudioVideo", "Audio", "Player"))
    startupWmClass.set("Echo")
    iconFile.set(rootProject.layout.projectDirectory.file("apps/android/src/main/ic_launcher-playstore.png"))
}

configureEchoDesktopCorePackaging(
    appBinaryName = appBinaryName,
    coreBinaryName = coreBinaryName,
)
