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
                    appBinaryName = appBinaryName,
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
    appBinaryName: String,
    coreBinaryName: String,
) {
    val isWindows = targetName == "mingwX64"
    val isLinux = targetName == "linuxX64" || targetName == "linuxArm64"
    val coreSrcName = if (isWindows) "$coreBinaryName.exe" else "$coreBinaryName.kexe"
    val coreDestName = if (isWindows) "$coreBinaryName.exe" else coreBinaryName
    val coreReleaseBinProvider = coreProject.layout.buildDirectory.file("bin/$targetName/coreReleaseExecutable/$coreSrcName")
    val coreDebugBinProvider = coreProject.layout.buildDirectory.file("bin/$targetName/coreDebugExecutable/$coreSrcName")
    val appRunRunnerBlock = if (isLinux) buildLinuxAppRunKeepAliveBlock(appBinaryName, coreBinaryName) else ""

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
            if (isLinux) {
                prepTask.inputs.property("echoLinuxAppRunKeepAlive", appRunRunnerBlock)
                prepTask.doLast(PatchLinuxAppRunAction(appRunRunnerBlock))
            }
        }
    }
}

internal fun buildLinuxAppRunKeepAliveBlock(
    appBinaryName: String,
    coreBinaryName: String,
): String = """
export APPDIR

# Outside an AppImage mount (e.g. extracted AppDir), exec directly without a supervisor shell.
if [ -z "${'$'}{APPIMAGE:-}" ]; then
    exec "${'$'}APPDIR/usr/bin/$appBinaryName" "${'$'}@"
fi

"${'$'}APPDIR/usr/bin/$appBinaryName" "${'$'}@"
status=${'$'}?

read_lock_core_pid() {
    cache_base="${'$'}{XDG_CACHE_HOME:-${'$'}{HOME:-/tmp}/.cache}"
    lock_file="${'$'}cache_base/echo/echo-core.lock"
    [ -r "${'$'}lock_file" ] || return 1
    IFS='|' read -r _ _ pid _ < "${'$'}lock_file" 2>/dev/null || return 1
    case "${'$'}pid" in
        ''|*[!0-9]*) return 1 ;;
    esac
    exe=${'$'}(readlink "/proc/${'$'}pid/exe" 2>/dev/null) || return 1
    case "${'$'}exe" in
        "${'$'}APPDIR"/*)
            printf '%s\n' "${'$'}pid"
            return 0
            ;;
    esac
    return 1
}

find_appdir_child_pid() {
    for comm_file in /proc/[0-9]*/comm; do
        read -r comm < "${'$'}comm_file" 2>/dev/null || continue
        case "${'$'}comm" in
            $appBinaryName*|$coreBinaryName*|echo*)
                pid="${'$'}{comm_file#/proc/}"
                pid="${'$'}{pid%/comm}"
                [ "${'$'}pid" = "${'$'}${'$'}" ] && continue
                exe=${'$'}(readlink "/proc/${'$'}pid/exe" 2>/dev/null) || continue
                case "${'$'}exe" in
                    "${'$'}APPDIR"/*)
                        printf '%s\n' "${'$'}pid"
                        return 0
                        ;;
                esac
                ;;
        esac
    done
    return 1
}

signaled=0
sleep_pid=""
watched_pid=""
on_signal() {
    signaled=1
    if [ -n "${'$'}watched_pid" ]; then
        kill -TERM "${'$'}watched_pid" 2>/dev/null || true
    fi
    if [ -n "${'$'}sleep_pid" ]; then
        kill "${'$'}sleep_pid" 2>/dev/null || true
    fi
}
trap on_signal INT TERM

# Keep the AppImage FUSE mount alive while echo-core (or any reopened UI/worker from this
# APPDIR) is still running so detaching to the tray never unmounts echo-core's binary.
while :; do
    watched_pid=${'$'}(read_lock_core_pid) || watched_pid=${'$'}(find_appdir_child_pid) || break
    if [ "${'$'}signaled" -eq 1 ]; then
        kill -TERM "${'$'}watched_pid" 2>/dev/null || true
    fi
    while kill -0 "${'$'}watched_pid" 2>/dev/null; do
        sleep 1 &
        sleep_pid=${'$'}!
        wait "${'$'}sleep_pid" 2>/dev/null || true
        sleep_pid=""
    done
    watched_pid=""
done

exit "${'$'}status"
""".trimIndent()

private class PatchLinuxAppRunAction(
    private val keepAliveBlock: String,
) : Action<Task> {
    override fun execute(task: Task) {
        val outputRoot = task.outputs.files.singleFile
        val appRun = File(outputRoot, "AppRun")
        if (!appRun.isFile) return
        val preamble = appRun.readLines()
            .filterNot { it.trimStart().startsWith("exec ") }
            .joinToString("\n") { line ->
                line.replace("&& pwd)\"", "&& pwd -P)\"")
            }
            .trimEnd()
        appRun.writeText("$preamble\n\n$keepAliveBlock\n")
        appRun.setExecutable(true, false)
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
