@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.platform.decodeDesktopDroppedPath
import dev.brahmkshatriya.echo.app.platform.decodeLocalFileUri
import dev.brahmkshatriya.echo.app.platform.desktopCurrentWorkingDirectory
import dev.brahmkshatriya.echo.app.platform.desktopExpandHome
import dev.brahmkshatriya.echo.app.platform.desktopIsExistingRegularFile
import dev.brahmkshatriya.echo.app.platform.desktopPathSeparator
import dev.brahmkshatriya.echo.app.platform.nativePathToFileUri
import dev.brahmkshatriya.echo.app.playback.LocalAudioFile
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import dev.brahmkshatriya.echo.app.playback.isPlayableAudioFile
import dev.brahmkshatriya.echo.core.EchoCoreClient
import kotlin.experimental.ExperimentalNativeApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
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

private fun isAbsoluteNativePath(path: String): Boolean =
    path.startsWith("/") || (
        path.length >= 3 && path[0].isLetter() && path[1] == ':' &&
            (path[2] == '\\' || path[2] == '/')
        )

fun resolveDesktopLocalFilePath(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return null
    }
    val unprefixed = desktopExpandHome(decodeLocalFileUri(trimmed))
    val absolute = if (isAbsoluteNativePath(unprefixed)) {
        unprefixed
    } else {
        val cwd = desktopCurrentWorkingDirectory()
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

suspend fun playDesktopLocalAudioFiles(
    session: PlayerSession,
    extensions: ExtensionComponent,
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
    return session.playLocalAudioFilesWithOfflineExtension(
        files = audioFiles,
        extensions = extensions,
    )
}

object DesktopExtensionCli {
    /**
     * Parses legacy desktop launcher arguments (`--install`, `--uninstall`, `--list-extensions`,
     * audio files, deep-link URLs) and routes them through the unified `echo-core` protocol.
     */
    fun runWithRemoteCore(args: Array<String>): DesktopCliOutcome {
        val parsed = parseEchoCliArgs(args) { resolveDesktopLocalFilePath(it) != null }
        if (parsed.showHelp) {
            println(echoCliUsage())
            return DesktopCliOutcome.Exit(0)
        }
        if (parsed.missingValueOptions.isNotEmpty() || parsed.unknownOptions.isNotEmpty()) {
            parsed.missingValueOptions.forEach { printErrLine("Missing value for $it") }
            parsed.unknownOptions.forEach { printErrLine("Unknown arg: $it") }
            printErrLine("")
            printErrLine(echoCliUsage())
            return DesktopCliOutcome.Exit(2)
        }
        val resolvedPlayFiles = parsed.playFiles.map { target ->
            resolveDesktopLocalFilePath(target) ?: target
        }
        if (!parsed.hasCliActions) {
            return DesktopCliOutcome.LaunchGui(
                initialUrl = parsed.openUrl,
                initialPlayFiles = resolvedPlayFiles,
            )
        }

        val resolvedInstallTargets = parsed.installTargets.map { target ->
            resolveDesktopLocalFilePath(target) ?: target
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
            executeLegacyCoreActions(parsed, resolvedInstallTargets, resolvedPlayFiles)
        }
        return DesktopCliOutcome.Exit(exitCode)
    }

    private suspend fun executeLegacyCoreActions(
        parsed: EchoCliCommand,
        resolvedInstallTargets: List<String>,
        resolvedPlayFiles: List<String>,
    ): Int {
        val connected = EchoCoreClient.ensureCoreAndConnect(enableTray = false)
        if (connected == null) {
            printErrLine("Could not reach echo-core.")
            return 1
        }
        val client = connected.first
        val spawnedNewCore = connected.second
        var anyError = false
        try {
            client.initialize()
            for (target in resolvedInstallTargets) {
                val ok = installLegacyTarget(client, target)
                if (!ok) anyError = true
            }
            for (idOrPkg in parsed.uninstallTargets) {
                client.uninstallByIdOrPackage(idOrPkg).fold(
                    onSuccess = { pkgId -> println("Uninstalled $pkgId") },
                    onFailure = { err ->
                        printErrLine("Uninstall failed for '$idOrPkg': ${err.message ?: err}")
                        anyError = true
                    },
                )
            }
            if (parsed.listExtensions) {
                printRemoteExtensionsList(client)
            }
            if (resolvedPlayFiles.isNotEmpty()) {
                client.playLocalFilesSync(resolvedPlayFiles)
            }
            if (parsed.openUrl != null) {
                client.handleIncomingUrl(parsed.openUrl, allowFallbackAll = false)
            }
        } finally {
            if (spawnedNewCore && resolvedPlayFiles.isEmpty()) {
                client.shutdownCoreAndClose()
            } else {
                client.close()
            }
        }
        return if (anyError) 1 else 0
    }

    private suspend fun installLegacyTarget(client: EchoCoreClient, target: String): Boolean {
        val localPath = resolveDesktopLocalFilePath(target)
        val result = when {
            localPath != null -> client.installLocalFilePath(localPath)
            isLikelyLocalFilePath(target) ->
                Result.failure(IllegalArgumentException("Extension file not found: $target"))
            else -> client.installFromSource(target)
        }
        return result.fold(
            onSuccess = { ids ->
                println("Installed ${ids.joinToString(", ")}")
                true
            },
            onFailure = { err ->
                printErrLine("Install failed for '$target': ${err.message ?: err}")
                false
            },
        )
    }

    private suspend fun printRemoteExtensionsList(client: EchoCoreClient) {
        val exts = client.getRuntimeStatus().extensions.extensions
        if (exts.isEmpty()) {
            println("No extensions yet.")
            return
        }
        for (ext in exts) {
            val ver = ext.manifest.version.takeIf(String::isNotBlank)?.let { " v$it" }.orEmpty()
            val stateLabel = when (val st = ext.state) {
                RemoteExtensionLoadState.Unloaded -> "Unloaded"
                RemoteExtensionLoadState.Loading -> "Loading"
                RemoteExtensionLoadState.Loaded -> "Loaded"
                RemoteExtensionLoadState.Disabled -> "Disabled"
                is RemoteExtensionLoadState.Error -> "Error(${st.message})"
            }
            println("${ext.id}\t${ext.entry.name}$ver\t${ext.manifest.runtime.name}\t${ext.source.name}\t$stateLabel\t${ext.manifest.packageId}")
        }
    }
}
