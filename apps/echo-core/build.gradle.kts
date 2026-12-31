import dev.brahmkshatriya.echo.buildlogic.configureEchoDesktopReleaseBinary
import dev.brahmkshatriya.echo.buildlogic.configureEchoLinuxTrayBridge
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.konan.target.Family

plugins {
    alias(libs.plugins.kotlinMultiplatform)
}

group = property("GROUP").toString()
version = property("VERSION").toString()

kotlin {
    val linuxTargets = listOf(linuxX64(), linuxArm64())
    val desktopTargets = linuxTargets + listOf(mingwX64(), macosArm64())

    linuxTargets.forEach { it.configureEchoLinuxTrayBridge(project) }

    desktopTargets.forEach { target ->
        target.binaries.executable("core", listOf(NativeBuildType.DEBUG, NativeBuildType.RELEASE)) {
            baseName = "echo-core"
            entryPoint = "dev.brahmkshatriya.echo.core.coreMain"
            if (target.konanTarget.family == Family.MINGW) {
                linkerOpts("-lshell32", "-lgdi32", "-luser32")
            }
            configureEchoDesktopReleaseBinary(this)
        }
    }

    applyDefaultHierarchyTemplate()

    sourceSets {
        val desktopNativeMain = create("desktopNativeMain") {
            dependsOn(nativeMain.get())
            dependencies {
                implementation(projects.core)
                implementation(libs.ktor.network)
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
    }
}
