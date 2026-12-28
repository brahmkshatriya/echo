import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.Exec
import org.jetbrains.kotlin.gradle.plugin.mpp.Executable
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.konan.target.Family

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeNative)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.runtimeLoaderHost)
}

group = property("GROUP").toString()
version = property("VERSION").toString()

runtimeLoaderHost {
    openWorld.set(true)
    releaseMode.set(true)
    entryPoint.set("dev.brahmkshatriya.echo.main")
    executableName.set("echo")
    executableNames.put("mingwX64", "echo.exe")
    targetLinkerOptions.put("linuxX64", listOf("-lEGL"))
    targetLinkerOptions.put("linuxArm64", listOf("-lEGL"))
    targetLinkerOptions.put("macosArm64", listOf("-lSDL3"))
    openWorldExportLibraries.set(
        listOf(
            "stdlib",
            "org.jetbrains.kotlinx:kotlinx-coroutines-core",
            "org.jetbrains.kotlinx:kotlinx-serialization-core",
            "org.jetbrains.kotlinx:kotlinx-serialization-json",
            "org.jetbrains.kotlinx:kotlinx-io-core",
            "org.jetbrains.kotlinx:kotlinx-io-bytestring",
            "org.jetbrains.kotlinx:atomicfu",
            "io.ktor:ktor-client-core",
            "io.ktor:ktor-http",
            "io.ktor:ktor-utils",
            "io.ktor:ktor-io",
            "io.ktor:ktor-serialization",
            "io.ktor:ktor-events",
            "io.ktor:ktor-websockets",
            "io.ktor:ktor-websocket-serialization",
            "io.ktor:ktor-sse",
            "androidx.annotation:annotation",
            "androidx.collection:collection",
            "androidx.compose.runtime:*",
            "org.jetbrains.compose.runtime:*",
            "dev.brahmkshatriya.compose.runtime:*",
            "dev.brahmkshatriya.compose.ui:ui",
            "dev.brahmkshatriya.compose.ui:ui-graphics",
            "dev.brahmkshatriya.compose.ui:ui-text",
            "dev.brahmkshatriya.compose.ui:ui-unit",
            "dev.brahmkshatriya.compose.ui:ui-geometry",
            "dev.brahmkshatriya.compose.ui:ui-util",
            "dev.brahmkshatriya.compose.ui:ui-backhandler",
            "dev.brahmkshatriya.compose.foundation:*",
            "dev.brahmkshatriya.compose.animation:*",
            "dev.brahmkshatriya.compose.material3:material3",
            "dev.brahmkshatriya.echo:lib",
            "dev.brahmkshatriya.runtimeloader:runtime-loader",
            "dev.brahmkshatriya.echo:client",
        ),
    )
    openWorldExportSymbolFilters.put(
        "dev.brahmkshatriya.echo:client",
        listOf(
            "dev.brahmkshatriya.echo.app.extensions.ComposableFeedItem",
            "dev.brahmkshatriya.echo.app.extensions.FeedItemScope",
            "dev.brahmkshatriya.echo.app.extensions.ScreenScope",
            "dev.brahmkshatriya.echo.app.extensions.EchoNavigator",
            "dev.brahmkshatriya.echo.app.extensions.ExtensionRoute",
            "dev.brahmkshatriya.echo.app.extensions.PlayerEngineScope",
            "dev.brahmkshatriya.echo.app.extensions.NativeEchoScope",
            "dev.brahmkshatriya.echo.app.extensions.NativeHostContext",
            "dev.brahmkshatriya.echo.app.extensions.NativeItemAction",
            "dev.brahmkshatriya.echo.app.extensions.NativeActionIcon",
            "dev.brahmkshatriya.echo.app.extensions.EchoHistoryReader",
            "dev.brahmkshatriya.echo.app.extensions.NativeExtension",
            "dev.brahmkshatriya.echo.app.extensions#nativeExtension",
            "dev.brahmkshatriya.echo.app.playback.",
        ),
    )
    openWorldExcludeSymbols.set(
        listOf(
            "androidx.compose.material3.internal.",
            "androidx.compose.material3.tokens.",
            "androidx.compose.runtime.tooling.",
            "androidx.compose.runtime.external.",
        ),
    )
}

kotlin {
    desktopNative {
        binaries.executable {
            entryPoint = "dev.brahmkshatriya.echo.main"
        }
    }

    targets.withType(KotlinNativeTarget::class.java).configureEach {
        binaries.withType(Executable::class.java).configureEach {
            baseName = "echo"
            if (buildType == NativeBuildType.RELEASE) {
                freeCompilerArgs += listOf("-Xbinary=smallBinary=true")
                if (konanTarget.family == Family.LINUX) {
                    linkerOpts("--gc-sections", "--icf=safe", "-O2")
                }
            }
        }
    }

    sourceSets {
        desktopNativeMain.dependencies {
            implementation(projects.client)
            implementation(projects.exts.kmplayer)
            implementation(projects.exts.offline)
            implementation(libs.compose.native.desktop)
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
    binaryName.set("echo")
    executableName.set("echo")
    description.set("Music, but better")
    categories.set(listOf("AudioVideo", "Audio", "Player"))
    startupWmClass.set("Echo")
    iconFile.set(rootProject.layout.projectDirectory.file("apps/android/src/main/ic_launcher-playstore.png"))
}

val desktopRuntimeTargets = listOf("linuxX64", "linuxArm64", "mingwX64", "macosArm64")
gradle.projectsEvaluated {
    for (targetName in desktopRuntimeTargets) {
        val suffix = targetName.replaceFirstChar(Char::uppercaseChar)
        val buildTask = tasks.findByName("runtimeLoaderNativeBuild$suffix") ?: continue
        val outDir = layout.buildDirectory.dir("runtime-loader/$targetName/out")
        val aggregateTaskName = "${targetName}AggregateResources"

        val stageTask = tasks.register<Copy>("stageRuntimeLoaderResources$suffix") {
            group = "runtime loader"
            description = "Stages Compose resources and exports the Echo Host SDK pointer for $targetName."
            dependsOn(buildTask)
            if (tasks.findByName(aggregateTaskName) != null) {
                dependsOn(aggregateTaskName)
                from(layout.buildDirectory.dir("kotlin-multiplatform-resources/aggregated-resources/$targetName"))
            }
            into(outDir.map { it.dir("resources") })
            doLast {
                val sdkFile = outDir.get().file("host-sdk.properties").asFile
                if (sdkFile.isFile) {
                    val exportDir = File(System.getProperty("user.home"), ".echo/native-host-sdk/$targetName")
                    exportDir.mkdirs()
                    sdkFile.copyTo(File(exportDir, "host-sdk.properties"), overwrite = true)
                }
            }
        }
        buildTask.finalizedBy(stageTask)

        val executableName = if (targetName == "mingwX64") "echo.exe" else "echo"
        tasks.register<Exec>("runEchoRuntimeLoader$suffix") {
            group = "runtime loader"
            description = "Runs the open-world runtime-loader-enabled Echo Desktop binary for $targetName."
            dependsOn(buildTask, stageTask)
            executable = outDir.get().file(executableName).asFile.absolutePath
            workingDir = outDir.get().asFile
            environment("COMPOSE_RESOURCE_ROOT", outDir.get().dir("resources").asFile.absolutePath)
        }
    }
}
