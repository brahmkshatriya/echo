package dev.brahmkshatriya.echo.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import java.io.File
import javax.inject.Inject

/**
 * Compiles and archives the native Linux D-Bus tray bridge static library (`libecho_tray.a`)
 * using the Kotlin/Native Konan GCC sysroot or configured cross-compiler override.
 */
@CacheableTask
abstract class BuildLinuxTrayBridgeTask : DefaultTask() {
    @get:Inject
    protected abstract val execOperations: ExecOperations

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val includeDir: DirectoryProperty

    @get:Input
    abstract val targetName: Property<String>

    @get:Input
    abstract val konanDirPath: Property<String>

    @get:Input
    abstract val compilerOverride: Property<String>

    @get:Input
    abstract val archiverOverride: Property<String>

    @get:Input
    abstract val dbusCflags: ListProperty<String>

    @get:OutputFile
    abstract val archiveFile: RegularFileProperty

    @TaskAction
    fun build() {
        val target = targetName.get()
        val hostArm = System.getProperty("os.arch") in setOf("aarch64", "arm64")
        val konanDeps = File(konanDirPath.get(), "dependencies")
        val outArchive = archiveFile.get().asFile
        outArchive.parentFile.mkdirs()

        val workDir = temporaryDir.apply {
            deleteRecursively()
            mkdirs()
        }
        val objectFile = File(workDir, "echo_tray.o")

        val resolvedCompiler = compilerOverride.get().trim().ifEmpty {
            when (target) {
                "linuxArm64" -> if (!hostArm) {
                    findKonanGccTool(konanDeps, "aarch64-unknown-linux-gnu-gcc-", "aarch64-unknown-linux-gnu-g++")
                        ?: "aarch64-linux-gnu-g++"
                } else {
                    "c++"
                }
                "linuxX64" -> if (hostArm) {
                    "x86_64-linux-gnu-g++"
                } else {
                    findKonanGccTool(konanDeps, "x86_64-unknown-linux-gnu-gcc-", "x86_64-unknown-linux-gnu-g++")
                        ?: "c++"
                }
                else -> "c++"
            }
        }
        val compilerCmd = resolvedCompiler.split(Regex("\\s+")).filter(String::isNotEmpty)
        execOperations.exec {
            commandLine(
                compilerCmd +
                    listOf("-O2", "-fPIC", "-std=c++17", "-I${includeDir.get().asFile.absolutePath}") +
                    dbusCflags.get() +
                    listOf("-c", sourceFile.get().asFile.absolutePath, "-o", objectFile.absolutePath),
            )
        }.assertNormalExitValue()

        val resolvedArchiver = archiverOverride.get().trim().ifEmpty {
            when (target) {
                "linuxArm64" -> if (!hostArm) {
                    findKonanGccTool(konanDeps, "aarch64-unknown-linux-gnu-gcc-", "aarch64-unknown-linux-gnu-ar")
                        ?: "ar"
                } else {
                    "ar"
                }
                "linuxX64" -> if (!hostArm) {
                    findKonanGccTool(konanDeps, "x86_64-unknown-linux-gnu-gcc-", "x86_64-unknown-linux-gnu-ar")
                        ?: "ar"
                } else {
                    "ar"
                }
                else -> "ar"
            }
        }
        outArchive.delete()
        execOperations.exec {
            commandLine(resolvedArchiver, "rcs", outArchive.absolutePath, objectFile.absolutePath)
        }.assertNormalExitValue()
    }
}

/**
 * Generates the cinterop `.def` file pointing at the compiled Linux D-Bus tray static archive.
 */
@DisableCachingByDefault(because = "Generates a cinterop .def file containing a machine-specific libraryPaths value")
abstract class GenerateEchoTrayDefTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val archiveFile: RegularFileProperty

    @get:OutputFile
    abstract val defFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val archive = archiveFile.get().asFile
        val out = defFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText(
            """
            headers = echo_tray.h
            headerFilter = echo_tray.h
            package = dev.brahmkshatriya.echo.core.tray
            staticLibraries = ${archive.name}
            libraryPaths = ${archive.parentFile.absolutePath}
            linkerOpts = -ldbus-1 -lstdc++
            """.trimIndent() + "\n",
        )
    }
}

/**
 * Wires the native Linux D-Bus tray static library compilation and `echoTray` cinterop for a
 * Linux [KotlinNativeTarget] inside `:apps:echo-core`.
 */
fun KotlinNativeTarget.configureEchoLinuxTrayBridge(project: Project) {
    val targetName = name
    val suffix = targetName.replaceFirstChar(Char::uppercaseChar)
    val stem = targetName.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").uppercase()
    val outputDir = project.layout.buildDirectory.dir("native/echo-tray/$targetName")
    val archiveFile = outputDir.map { it.file("libecho_tray.a") }
    val defFile = outputDir.map { it.file("echo-tray.def") }
    val includeDir = project.layout.projectDirectory.dir("src/nativeInterop/cinterop/include")

    val dbusCflagsProvider = project.providers.exec {
        commandLine("pkg-config", "--cflags", "dbus-1")
    }.standardOutput.asText.map { raw ->
        raw.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
    }

    val buildTask = project.tasks.register<BuildLinuxTrayBridgeTask>("buildEchoTray$suffix") {
        group = "echo"
        description = "Compiles and archives the native Linux D-Bus tray bridge for $targetName."
        dependsOn(":core:compileKotlin$suffix")
        sourceFile.set(project.layout.projectDirectory.file("src/nativeInterop/cinterop/echo_tray_linux.cpp"))
        this.includeDir.set(includeDir)
        this.targetName.set(targetName)
        konanDirPath.set(project.konanDataDirProvider())
        compilerOverride.set(project.providers.environmentVariable("ECHO_TRAY_${stem}_CXX").orElse(""))
        archiverOverride.set(project.providers.environmentVariable("ECHO_TRAY_${stem}_AR").orElse(""))
        dbusCflags.set(dbusCflagsProvider)
        this.archiveFile.set(archiveFile)
    }

    val writeDefTask = project.tasks.register<GenerateEchoTrayDefTask>("generateEchoTrayDef$suffix") {
        group = "echo"
        description = "Generates the cinterop definition file for the Linux D-Bus tray bridge ($targetName)."
        this.archiveFile.set(buildTask.flatMap(BuildLinuxTrayBridgeTask::archiveFile))
        this.defFile.set(defFile)
    }

    compilations.getByName("main").cinterops.create("echoTray") {
        definitionFile.set(writeDefTask.flatMap(GenerateEchoTrayDefTask::defFile))
        includeDirs.headerFilterOnly(includeDir.asFile)
        project.tasks.named(interopProcessingTaskName) {
            dependsOn(writeDefTask)
            inputs.file(buildTask.flatMap(BuildLinuxTrayBridgeTask::archiveFile))
        }
    }
}
