package dev.brahmkshatriya.echo.buildlogic

import org.gradle.api.Action
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.Sync
import org.gradle.kotlin.dsl.register
import java.io.File

private val DESKTOP_TARGETS = listOf("linuxX64", "linuxArm64", "mingwX64", "macosArm64")

/**
 * Registers desktop staging/run tasks (`stageDesktop*`, `stageDesktopDebug*`, `runDesktop*`,
 * `runDesktopDebug*`) and copies the headless `echo-core` binary into Compose Native distribution
 * packages (`prepare*AppDir`, `prepare*AppBundle`, `prepare*Distribution`).
 */
fun Project.configureEchoDesktopCorePackaging(
    appBinaryName: String,
    coreBinaryName: String,
    coreProjectPath: String = ":apps:echo-core",
) {
    gradle.projectsEvaluated {
        val coreProject = rootProject.project(coreProjectPath)
        for (targetName in DESKTOP_TARGETS) {
            val suffix = targetName.replaceFirstChar(Char::uppercaseChar)
            val isWindows = targetName == "mingwX64"
            val uiExeName = if (isWindows) "$appBinaryName.exe" else appBinaryName
            val coreExeName = if (isWindows) "$coreBinaryName.exe" else coreBinaryName
            val aggregateTaskName = "${targetName}AggregateResources"

            registerDesktopStageTasks(
                coreProject = coreProject,
                targetName = targetName,
                suffix = suffix,
                isWindows = isWindows,
                appBinaryName = appBinaryName,
                coreBinaryName = coreBinaryName,
                uiExeName = uiExeName,
                coreExeName = coreExeName,
                aggregateTaskName = aggregateTaskName,
                isDebug = false,
            )
            registerDesktopStageTasks(
                coreProject = coreProject,
                targetName = targetName,
                suffix = suffix,
                isWindows = isWindows,
                appBinaryName = appBinaryName,
                coreBinaryName = coreBinaryName,
                uiExeName = uiExeName,
                coreExeName = coreExeName,
                aggregateTaskName = aggregateTaskName,
                isDebug = true,
            )

            val linkCoreReleaseTask = coreProject.tasks.findByName("linkCoreReleaseExecutable$suffix")
            val linkCoreDebugTask = coreProject.tasks.findByName("linkCoreDebugExecutable$suffix")
            if (linkCoreReleaseTask != null) {
                // Serialize the two heavy LTO release links so they never contend for heap simultaneously.
                tasks.findByName("linkReleaseExecutable$suffix")?.mustRunAfter(linkCoreReleaseTask)
                wireCoreIntoDesktopPackage(
                    coreProject = coreProject,
                    targetName = targetName,
                    linkCoreReleaseTask = linkCoreReleaseTask,
                    linkCoreDebugTask = linkCoreDebugTask,
                    coreBinaryName = coreBinaryName,
                )
            }
        }
    }
}

private fun Project.registerDesktopStageTasks(
    coreProject: Project,
    targetName: String,
    suffix: String,
    isWindows: Boolean,
    appBinaryName: String,
    coreBinaryName: String,
    uiExeName: String,
    coreExeName: String,
    aggregateTaskName: String,
    isDebug: Boolean,
) {
    val variantCap = if (isDebug) "Debug" else "Release"
    val uiDirName = if (isDebug) "debugExecutable" else "releaseExecutable"
    val coreDirName = if (isDebug) "coreDebugExecutable" else "coreReleaseExecutable"
    val linkUiTask = tasks.findByName("link${variantCap}Executable$suffix") ?: return
    val linkCoreTask = coreProject.tasks.findByName("linkCore${variantCap}Executable$suffix")
    val stageDir = layout.buildDirectory.dir(
        if (isDebug) "desktop-dist-debug/$targetName" else "desktop-dist/$targetName",
    )
    val stageTaskName = if (isDebug) "stageDesktopDebug$suffix" else "stageDesktop$suffix"
    val runTaskName = if (isDebug) "runDesktopDebug$suffix" else "runDesktop$suffix"

    val stageTask = tasks.register<Sync>(stageTaskName) {
        group = "application"
        description = "Stages the $variantCap $appBinaryName GUI/CLI, headless $coreBinaryName daemon, and resources for $targetName."
        dependsOn(linkUiTask)
        if (linkCoreTask != null) dependsOn(linkCoreTask)
        if (tasks.findByName(aggregateTaskName) != null) dependsOn(aggregateTaskName)

        from(layout.buildDirectory.file("bin/$targetName/$uiDirName/${if (isWindows) "$appBinaryName.exe" else "$appBinaryName.kexe"}")) {
            rename { uiExeName }
        }
        if (linkCoreTask != null) {
            from(coreProject.layout.buildDirectory.file("bin/$targetName/$coreDirName/${if (isWindows) "$coreBinaryName.exe" else "$coreBinaryName.kexe"}")) {
                rename { coreExeName }
            }
        }
        if (tasks.findByName(aggregateTaskName) != null) {
            from(layout.buildDirectory.dir("kotlin-multiplatform-resources/aggregated-resources/$targetName")) {
                into("resources")
            }
        }
        into(stageDir)
        if (!isWindows) {
            doLast(SetStagedExecutablesAction(stageDir, listOf(uiExeName, coreExeName)))
        }
    }

    tasks.register<Exec>(runTaskName) {
        group = "application"
        description = "Runs the staged $variantCap $appBinaryName GUI + headless $coreBinaryName bundle for $targetName."
        dependsOn(stageTask)
        executable = stageDir.get().file(uiExeName).asFile.absolutePath
        workingDir = stageDir.get().asFile
        environment("COMPOSE_RESOURCE_ROOT", stageDir.get().dir("resources").asFile.absolutePath)
    }
}

private fun Project.wireCoreIntoDesktopPackage(
    coreProject: Project,
    targetName: String,
    linkCoreReleaseTask: Task,
    linkCoreDebugTask: Task?,
    coreBinaryName: String,
) {
    val isWindows = targetName == "mingwX64"
    val coreSrcName = if (isWindows) "$coreBinaryName.exe" else "$coreBinaryName.kexe"
    val coreDestName = if (isWindows) "$coreBinaryName.exe" else coreBinaryName
    val coreReleaseBinProvider = coreProject.layout.buildDirectory.file("bin/$targetName/coreReleaseExecutable/$coreSrcName")
    val coreDebugBinProvider = coreProject.layout.buildDirectory.file("bin/$targetName/coreDebugExecutable/$coreSrcName")

    val taskPairs = when (targetName) {
        "linuxX64" -> listOf(
            "prepareLinuxX64ReleaseAppDir" to false,
            "prepareLinuxX64DebugAppDir" to true,
        )
        "linuxArm64" -> listOf(
            "prepareLinuxArm64ReleaseAppDir" to false,
            "prepareLinuxArm64DebugAppDir" to true,
        )
        "mingwX64" -> listOf("prepareWindowsX64ReleaseDistribution" to false)
        "macosArm64" -> listOf("prepareMacosArm64ReleaseAppBundle" to false)
        else -> return
    }
    val relativeSubDir = when (targetName) {
        "linuxX64", "linuxArm64" -> "usr/bin"
        "mingwX64" -> ""
        "macosArm64" -> "Contents/MacOS"
        else -> return
    }

    taskPairs.forEach { pair ->
        val taskName = pair.first
        val useDebug = pair.second
        val taskToWire = if (useDebug && linkCoreDebugTask != null) linkCoreDebugTask else linkCoreReleaseTask
        val binProvider = if (useDebug && linkCoreDebugTask != null) coreDebugBinProvider else coreReleaseBinProvider
        tasks.findByName(taskName)?.let { prepTask ->
            prepTask.dependsOn(taskToWire)
            prepTask.inputs.file(binProvider)
            prepTask.doLast(
                CopyCoreBinaryAction(
                    coreBinProvider = binProvider,
                    relativeSubDir = relativeSubDir,
                    coreDestName = coreDestName,
                    isWindows = isWindows,
                ),
            )
        }
    }
}

private class SetStagedExecutablesAction(
    private val stageDir: Provider<Directory>,
    private val executableNames: List<String>,
) : Action<Task> {
    override fun execute(task: Task) {
        val dir = stageDir.get()
        for (name in executableNames) {
            dir.file(name).asFile.takeIf(File::isFile)?.setExecutable(true, false)
        }
    }
}

private class CopyCoreBinaryAction(
    private val coreBinProvider: Provider<RegularFile>,
    private val relativeSubDir: String,
    private val coreDestName: String,
    private val isWindows: Boolean,
) : Action<Task> {
    override fun execute(task: Task) {
        val coreBin = coreBinProvider.get().asFile
        if (!coreBin.isFile) return
        val outputRoot = task.outputs.files.singleFile
        val targetDir = if (relativeSubDir.isEmpty()) outputRoot else File(outputRoot, relativeSubDir)
        targetDir.mkdirs()
        val dest = File(targetDir, coreDestName)
        coreBin.copyTo(dest, overwrite = true)
        if (!isWindows) dest.setExecutable(true, false)
    }
}
