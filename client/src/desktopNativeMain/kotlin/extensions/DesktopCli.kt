@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.decodeDesktopDroppedPath
import dev.brahmkshatriya.echo.app.platform.desktopExpandHome
import dev.brahmkshatriya.echo.app.platform.desktopIsExistingRegularFile
import dev.brahmkshatriya.echo.app.platform.desktopPathSeparator
import dev.brahmkshatriya.echo.app.platform.nativePathToFileUri
import dev.brahmkshatriya.echo.app.playback.LocalAudioFile
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import dev.brahmkshatriya.echo.app.playback.isPlayableAudioFile
import dev.brahmkshatriya.echo.app.playback.playLocalAudioFiles
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform as NativePlatform
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.posix.fprintf
import platform.posix.stderr

sealed interface DesktopCliOutcome {
    data class Exit(val code: Int) : DesktopCliOutcome
    data class LaunchGui(
        val initialUrl: String? = null,
        val initialPlayFiles: List<String> = emptyList(),
        val initialInstallTargets: List<String> = emptyList(),
        val initialUninstallTargets: List<String> = emptyList(),
    ) : DesktopCliOutcome
}

private fun printErrLine(message: String) {
    fprintf(stderr, "%s\n", message)
}

private fun currentWorkingDirectory(): String? =
    runCatching { FileSystem.SYSTEM.canonicalize(".".toPath()).toString() }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }

private fun isAbsoluteNativePath(path: String): Boolean =
    path.startsWith("/") || (
        path.length >= 3 && path[0].isLetter() && path[1] == ':' &&
            (path[2] == '\\' || path[2] == '/')
        )

private fun stripFileScheme(raw: String): String {
    if (!raw.startsWith("file://", ignoreCase = true)) return raw
    val stripped = raw.substring("file://".length)
    val withoutHost = if (stripped.startsWith("localhost/", ignoreCase = true)) {
        stripped.substring("localhost".length)
    } else {
        stripped
    }
    return if (
        NativePlatform.osFamily == OsFamily.WINDOWS &&
        withoutHost.length >= 4 &&
        withoutHost[0] == '/' &&
        withoutHost[1].isLetter() &&
        withoutHost[2] == ':'
    ) {
        withoutHost.substring(1)
    } else {
        withoutHost
    }
}

fun resolveDesktopLocalFilePath(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return null
    }
    val unprefixed = desktopExpandHome(stripFileScheme(trimmed))
    val absolute = if (isAbsoluteNativePath(unprefixed)) {
        unprefixed
    } else {
        val cwd = currentWorkingDirectory()
        val sep = desktopPathSeparator()
        if (cwd != null) "${cwd.trimEnd('/', '\\')}$sep$unprefixed" else unprefixed
    }
    return absolute.takeIf(::desktopIsExistingRegularFile)
}

suspend fun installDesktopExtensionTarget(
    extensions: ExtensionComponent,
    target: String,
    onProgress: (index: Int, total: Int, name: String, stage: String) -> Unit = { _, _, _, _ -> },
): Result<List<ManagedExtension>> {
    val localPath = resolveDesktopLocalFilePath(target)
    if (localPath != null) {
        return extensions.installLocalFilePath(localPath, onProgress)
    }
    if (isLikelyLocalFilePath(target)) {
        return Result.failure(IllegalArgumentException("Extension file not found: $target"))
    }
    return extensions.installFromSource(target, onProgress)
}

private fun formatExtensionState(state: ExtensionLoadState): String = when (state) {
    ExtensionLoadState.Unloaded -> "Unloaded"
    ExtensionLoadState.Loading -> "Loading"
    ExtensionLoadState.Loaded -> "Loaded"
    ExtensionLoadState.Disabled -> "Disabled"
    is ExtensionLoadState.Error -> "Error(${state.message})"
}

fun formatInstalledExtensionsSummary(loaded: List<ManagedExtension>): String =
    loaded.joinToString("\n") { ext ->
        val versionSuffix = ext.version.takeIf { it.isNotBlank() }?.let { " v$it" }.orEmpty()
        "Installed ${ext.name} (${ext.id})$versionSuffix [${ext.runtime.name}, ${formatExtensionState(ext.state)}]"
    }

fun formatExtensionsListing(extensions: List<ManagedExtension>): String {
    if (extensions.isEmpty()) return "No extensions installed."
    return extensions.joinToString("\n") { ext ->
        val versionSuffix = ext.version.takeIf { it.isNotBlank() }?.let { " v$it" }.orEmpty()
        "${ext.id}\t${ext.name}$versionSuffix\t${ext.runtime.name}\t${ext.source.name}\t${formatExtensionState(ext.state)}\t${ext.packageId}"
    }
}

fun playDesktopLocalAudioFiles(
    session: PlayerSession,
    paths: List<String>,
): Boolean {
    val audioFiles = paths.mapNotNull { raw ->
        val resolved = resolveDesktopLocalFilePath(raw)
            ?: decodeDesktopDroppedPath(raw).takeIf(::desktopIsExistingRegularFile)
            ?: return@mapNotNull null
        val fileName = resolved.substringAfterLast('/').substringAfterLast('\\')
        if (!isPlayableAudioFile(fileName)) return@mapNotNull null
        LocalAudioFile(
            uri = nativePathToFileUri(resolved),
            fileName = fileName,
            mimeType = guessAudioMimeType(fileName),
        )
    }
    return session.playLocalAudioFiles(audioFiles)
}

object DesktopExtensionCli {
    fun run(args: Array<String>): DesktopCliOutcome {
        val parsed = parseEchoCliArgs(args) { resolveDesktopLocalFilePath(it) != null }
        if (parsed.showHelp) {
            println(echoCliUsage())
            return DesktopCliOutcome.Exit(0)
        }
        if (parsed.missingValueOptions.isNotEmpty() || parsed.unknownOptions.isNotEmpty()) {
            parsed.missingValueOptions.forEach { printErrLine("Missing value for option: $it") }
            parsed.unknownOptions.forEach { printErrLine("Unknown argument: $it") }
            printErrLine("")
            printErrLine(echoCliUsage())
            return DesktopCliOutcome.Exit(2)
        }
        val resolvedPlayFiles = parsed.playFiles.map { target ->
            resolveDesktopLocalFilePath(target) ?: target
        }
        if (!parsed.hasCliActions) {
            val url = parsed.openUrl
            if (resolvedPlayFiles.isEmpty() && url == null) {
                return DesktopCliOutcome.LaunchGui()
            }
            val forwarded = runBlocking {
                val playForwarded = resolvedPlayFiles.isEmpty() ||
                    DesktopLinkIpc.tryForwardPlayFiles(resolvedPlayFiles)
                val urlForwarded = url == null || DesktopLinkIpc.tryForwardUrl(url)
                playForwarded && urlForwarded
            }
            return if (forwarded) {
                DesktopCliOutcome.Exit(0)
            } else {
                DesktopCliOutcome.LaunchGui(
                    initialUrl = url,
                    initialPlayFiles = resolvedPlayFiles,
                )
            }
        }

        val resolvedInstallTargets = parsed.installTargets.map { target ->
            resolveDesktopLocalFilePath(target) ?: target
        }

        val forwardedExit = runBlocking {
            tryForwardCliActions(parsed, resolvedInstallTargets, resolvedPlayFiles)
        }
        if (forwardedExit != null) {
            return DesktopCliOutcome.Exit(forwardedExit)
        }

        if (parsed.openGui) {
            return DesktopCliOutcome.LaunchGui(
                initialUrl = parsed.openUrl,
                initialPlayFiles = resolvedPlayFiles,
                initialInstallTargets = resolvedInstallTargets,
                initialUninstallTargets = parsed.uninstallTargets,
            )
        }

        val exitCode = runBlocking {
            runHeadlessCliActions(parsed, resolvedInstallTargets)
        }
        return DesktopCliOutcome.Exit(exitCode)
    }

    suspend fun handleIpcCommand(
        extensions: ExtensionComponent,
        session: PlayerSession,
        showWindow: () -> Unit,
        command: DesktopIpcCommand,
    ): DesktopIpcResponse = when (command) {
        is DesktopIpcCommand.OpenUrl -> {
            showWindow()
            extensions.handleIncomingUrl(command.url)
            DesktopIpcResponse.Ok()
        }
        is DesktopIpcCommand.PlayFiles -> {
            showWindow()
            val played = withContext(extensions.uiDispatcher) {
                playDesktopLocalAudioFiles(session, command.paths)
            }
            if (played) {
                DesktopIpcResponse.Ok()
            } else {
                DesktopIpcResponse.Error("No playable audio files found")
            }
        }
        DesktopIpcCommand.ShowWindow -> {
            showWindow()
            DesktopIpcResponse.Ok()
        }
        DesktopIpcCommand.ListExtensions -> {
            extensions.initialize()
            val list = withContext(extensions.uiDispatcher) { extensions.extensions.toList() }
            DesktopIpcResponse.Ok(formatExtensionsListing(list))
        }
        is DesktopIpcCommand.Install -> {
            val result = installDesktopExtensionTarget(extensions, command.target)
            result.fold(
                onSuccess = { loaded ->
                    extensions.postMessage("echo", "Installed ${loaded.joinToString { it.name }}")
                    DesktopIpcResponse.Ok(formatInstalledExtensionsSummary(loaded))
                },
                onFailure = { err ->
                    val message = err.message ?: "Failed to install '${command.target}'"
                    extensions.postMessage("echo", "Install failed: $message")
                    DesktopIpcResponse.Error(message)
                },
            )
        }
        is DesktopIpcCommand.Uninstall -> {
            val result = extensions.uninstallByIdOrPackage(command.idOrPackageId)
            result.fold(
                onSuccess = { pkgId ->
                    extensions.postMessage("echo", "Uninstalled $pkgId")
                    DesktopIpcResponse.Ok("Uninstalled $pkgId")
                },
                onFailure = { err ->
                    val message = err.message ?: "Failed to uninstall '${command.idOrPackageId}'"
                    DesktopIpcResponse.Error(message)
                },
            )
        }
    }

    private suspend fun tryForwardCliActions(
        parsed: EchoCliCommand,
        resolvedInstallTargets: List<String>,
        resolvedPlayFiles: List<String>,
    ): Int? {
        val commands = buildList {
            resolvedInstallTargets.forEach { add(DesktopIpcCommand.Install(it)) }
            parsed.uninstallTargets.forEach { add(DesktopIpcCommand.Uninstall(it)) }
            if (parsed.listExtensions) add(DesktopIpcCommand.ListExtensions)
            if (resolvedPlayFiles.isNotEmpty()) add(DesktopIpcCommand.PlayFiles(resolvedPlayFiles))
            if (parsed.openUrl != null) add(DesktopIpcCommand.OpenUrl(parsed.openUrl))
            else if (parsed.openGui && resolvedPlayFiles.isEmpty()) add(DesktopIpcCommand.ShowWindow)
        }
        if (commands.isEmpty()) return null

        val firstReply = DesktopLinkIpc.trySendCommand(commands.first()) ?: return null
        var anyError = !printIpcReply(firstReply)
        for (cmd in commands.drop(1)) {
            val reply = DesktopLinkIpc.trySendCommand(cmd)
            if (reply == null) {
                printErrLine("Lost connection to running Echo instance")
                return 1
            }
            if (!printIpcReply(reply)) anyError = true
        }
        return if (anyError) 1 else 0
    }

    private fun printIpcReply(reply: DesktopIpcResponse): Boolean = when (reply) {
        is DesktopIpcResponse.Ok -> {
            if (reply.message.isNotEmpty()) println(reply.message)
            true
        }
        is DesktopIpcResponse.Error -> {
            printErrLine("Error: ${reply.message}")
            false
        }
    }

    private suspend fun runHeadlessCliActions(
        parsed: EchoCliCommand,
        resolvedInstallTargets: List<String>,
    ): Int {
        val extensions = createExtensionComponent(
            dispatcher = Dispatchers.Default,
            uiDispatcher = Dispatchers.Default,
            watchDirectories = false,
            autoCheckUpdates = false,
        )
        var anyError = false
        try {
            extensions.initialize()
            for (target in resolvedInstallTargets) {
                val result = installDesktopExtensionTarget(extensions, target) { idx, total, name, stage ->
                    val progress = if (total > 1) " (${idx + 1}/$total)" else ""
                    println("$stage $name$progress...")
                }
                result.fold(
                    onSuccess = { loaded -> println(formatInstalledExtensionsSummary(loaded)) },
                    onFailure = { err ->
                        printErrLine("Error installing '$target': ${err.message ?: err}")
                        anyError = true
                    },
                )
            }
            for (idOrPkg in parsed.uninstallTargets) {
                extensions.uninstallByIdOrPackage(idOrPkg).fold(
                    onSuccess = { pkgId -> println("Uninstalled $pkgId") },
                    onFailure = { err ->
                        printErrLine("Error uninstalling '$idOrPkg': ${err.message ?: err}")
                        anyError = true
                    },
                )
            }
            if (parsed.listExtensions) {
                val list = withContext(extensions.uiDispatcher) { extensions.extensions.toList() }
                println(formatExtensionsListing(list))
            }
        } finally {
            extensions.closeAndJoin()
        }
        return if (anyError) 1 else 0
    }
}
