package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.dsl.CliArgs
import dev.brahmkshatriya.echo.dsl.CliExecutionScope
import dev.brahmkshatriya.echo.dsl.EchoScope
import dev.brahmkshatriya.echo.models.CliChoiceOption
import dev.brahmkshatriya.echo.models.CliCommandResult
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val OfflineCliJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
private class CliFolderInfo(
    val id: String,
    val label: String,
    val uri: String,
    val enabled: Boolean,
    val needsPermission: Boolean,
    val trackCount: Int,
)

@Serializable
private class CliStatsReply(
    val folders: Int,
    val tracks: Int,
    val albums: Int,
    val artists: Int,
    val playlists: Int,
    val likedTracks: Int,
    val genres: Int,
    val losslessTracks: Int,
)

@Serializable
private class CliScanReply(
    val changed: Boolean,
    val scannedFiles: Int,
    val totalFiles: Int,
    val tracks: Int,
    val albums: Int,
    val artists: Int,
    val inProgress: Boolean = false,
    val error: String? = null,
)

@Serializable
private class CliPlaylistInfo(
    val id: String,
    val title: String,
    val description: String? = null,
    val trackCount: Int,
    val editable: Boolean,
    val external: Boolean = false,
    val sourcePath: String? = null,
)

internal fun EchoScope.registerOfflineCli(
    controller: OfflineLibraryController,
) {
    cli {
        command(
            name = "add-folder",
            description = "Add a music folder",
        ) {
            alias("add")
            arg("path", description = "Folder path (prompts if omitted)", required = false)
            flag("no-scan", description = "Don't scan right away")
            handle { args -> handleAddFolder(controller, args) }
        }

        command(
            name = "remove-folder",
            description = "Remove a music folder",
        ) {
            alias("rm", "remove")
            arg("folder", description = "ID, label, or path (prompts if omitted)", required = false)
            flag("yes", shortName = "y", description = "Skip confirmation")
            handle { args -> handleRemoveFolder(controller, args) }
        }

        command(
            name = "list-folders",
            description = "List music folders",
        ) {
            alias("folders", "ls")
            handle { handleListFolders(controller) }
        }

        command(
            name = "rescan",
            description = "Scan folders for changes",
        ) {
            alias("scan")
            flag("force", shortName = "f", description = "Re-read tags for all files")
            handle { args -> handleRescan(controller, args) }
        }

        command(
            name = "stats",
            description = "Library stats",
        ) {
            handle { handleStats(controller) }
        }

        command(
            name = "playlists",
            description = "List, create, or delete playlists",
        ) {
            alias("pl")
            arg("action", description = "list, create, or delete", required = false)
            arg("target", description = "Playlist title or ID", required = false)
            option("description", shortName = "d", description = "Playlist description")
            flag("yes", shortName = "y", description = "Skip confirmation")
            handle { args -> handlePlaylists(controller, args) }
        }
    }
}

private suspend fun CliExecutionScope.handleAddFolder(
    controller: OfflineLibraryController,
    args: CliArgs,
): CliCommandResult {
    controller.loadState()
    val chosenPath = args.arg(0)?.trim()?.takeIf(String::isNotEmpty)
        ?: promptForFolderPath(controller)
        ?: return CliCommandResult(exitCode = 1, message = "Cancelled")

    val added = controller.addRootPath(chosenPath, waitForScan = false, triggerScan = false)
        ?: return CliCommandResult(exitCode = 1, message = "Can't read folder: $chosenPath")

    println("Added folder: ${added.label} (${added.uri})")
    var scanInProgress = false
    if (!args.flag("no-scan")) {
        val scanReply = runCliScanWithProgress(controller, forceReparse = false)
        scanInProgress = scanReply.inProgress
    }
    val trackCount = controller.database.countTracksByRoot()[added.id] ?: 0
    val info = CliFolderInfo(
        id = added.id,
        label = added.label,
        uri = added.uri,
        enabled = added.enabled,
        needsPermission = added.needsPermission,
        trackCount = trackCount,
    )
    val suffix = if (scanInProgress) " (scan continuing; run 'rescan' to resume)" else ""
    return CliCommandResult(
        exitCode = 0,
        message = "Added '${added.label}' ($trackCount tracks)$suffix",
        dataJson = OfflineCliJson.encodeToString(info),
    )
}

private suspend fun CliExecutionScope.promptForFolderPath(
    controller: OfflineLibraryController,
): String? {
    val existingIds = controller.roots.value.mapTo(hashSetOf()) { it.id }
    val suggested = controller.source.suggestedMusicFolders().filter { it.id !in existingIds }
    if (suggested.isNotEmpty()) {
        val options = suggested.map { root ->
            CliChoiceOption(id = root.uri, label = root.label, detail = root.uri)
        } + CliChoiceOption(id = CUSTOM_PATH_CHOICE, label = "Enter a custom folder path…")
        val picked = choose("Choose a music folder to add", options) ?: return null
        if (picked != CUSTOM_PATH_CHOICE) {
            return picked
        }
    }
    return prompt("Music folder path")?.trim()?.takeIf(String::isNotEmpty)
}

private suspend fun CliExecutionScope.handleRemoveFolder(
    controller: OfflineLibraryController,
    args: CliArgs,
): CliCommandResult {
    controller.loadState()
    val roots = controller.roots.value
    if (roots.isEmpty()) {
        println("No music folders yet.")
        return CliCommandResult(exitCode = 0)
    }
    val query = args.arg(0)?.trim()?.takeIf(String::isNotEmpty)
    val target = if (query != null) {
        roots.firstOrNull {
            it.id == query ||
                it.label.equals(query, ignoreCase = true) ||
                it.uri == query ||
                it.uri.removePrefix("file://") == query
        } ?: return CliCommandResult(exitCode = 1, message = "Folder not found: $query")
    } else {
        val options = roots.map { root ->
            CliChoiceOption(id = root.id, label = root.label, detail = root.uri)
        }
        val selectedId = choose("Select folder to remove", options)
            ?: return CliCommandResult(exitCode = 1, message = "Cancelled")
        roots.firstOrNull { it.id == selectedId }
            ?: return CliCommandResult(exitCode = 1, message = "Folder not found")
    }

    if (!args.flag("yes")) {
        val ok = confirm("Remove '${target.label}' (${target.uri}) from offline library?", default = false)
        if (!ok) return CliCommandResult(exitCode = 1, message = "Cancelled")
    }
    controller.removeRoot(target.id)
    return CliCommandResult(
        exitCode = 0,
        message = "Removed '${target.label}'",
        dataJson = OfflineCliJson.encodeToString(target),
    )
}

private suspend fun CliExecutionScope.handleListFolders(
    controller: OfflineLibraryController,
): CliCommandResult {
    controller.loadState()
    val roots = controller.roots.value
    val countsByRoot = controller.database.countTracksByRoot()
    val entries = roots.map { root ->
        CliFolderInfo(
            id = root.id,
            label = root.label,
            uri = root.uri,
            enabled = root.enabled,
            needsPermission = root.needsPermission,
            trackCount = countsByRoot[root.id] ?: 0,
        )
    }
    if (entries.isEmpty()) {
        println("No folders yet. Run `echoapp --cli ext echo-offline add-folder <path>`.")
    } else {
        for (entry in entries) {
            val status = if (entry.needsPermission) " [needs-permission]" else ""
            println("${entry.label} (${entry.trackCount} tracks)$status - ${entry.uri} [${entry.id}]")
        }
    }
    return CliCommandResult(
        exitCode = 0,
        dataJson = OfflineCliJson.encodeToString(entries),
    )
}

private suspend fun CliExecutionScope.handleRescan(
    controller: OfflineLibraryController,
    args: CliArgs,
): CliCommandResult {
    val force = args.flag("force")
    val reply = runCliScanWithProgress(controller, forceReparse = force)
    if (!reply.error.isNullOrBlank()) {
        cli.error("Scan error: ${reply.error}")
        return CliCommandResult(
            exitCode = 1,
            message = reply.error,
            dataJson = OfflineCliJson.encodeToString(reply),
        )
    }
    if (reply.inProgress) {
        val progressMsg = if (reply.totalFiles > 0) {
            "Scan checkpoint saved (${reply.scannedFiles}/${reply.totalFiles} files, ${reply.tracks} tracks indexed so far). Run 'rescan' to continue."
        } else {
            "Scan still discovering files (${reply.tracks} tracks indexed so far). Run 'rescan' to continue."
        }
        println(progressMsg)
        return CliCommandResult(
            exitCode = 0,
            message = progressMsg,
            dataJson = OfflineCliJson.encodeToString(reply),
        )
    }
    val status = if (reply.changed) "Library updated" else "Already up to date"
    println("$status: ${reply.tracks} tracks, ${reply.albums} albums, ${reply.artists} artists")
    return CliCommandResult(
        exitCode = 0,
        dataJson = OfflineCliJson.encodeToString(reply),
    )
}

private suspend fun CliExecutionScope.runCliScanWithProgress(
    controller: OfflineLibraryController,
    forceReparse: Boolean,
): CliScanReply {
    var lastPrintedFiles = -1
    var lastPrintedLabel: String? = null

    suspend fun printProgressIfMilestone(state: OfflineScanState) {
        if (!state.isScanning) return
        val label = state.currentRootLabel ?: "library"
        val milestone = state.scannedFiles == state.totalFiles ||
            state.scannedFiles == 0 ||
            state.scannedFiles - lastPrintedFiles >= 25 ||
            label != lastPrintedLabel
        if (!milestone) return
        lastPrintedFiles = state.scannedFiles
        lastPrintedLabel = label
        if (state.totalFiles > 0) {
            println("Scanning $label: ${state.scannedFiles}/${state.totalFiles} files…")
        } else {
            println("Scanning $label…")
        }
    }

    val startedAtMs = offlineNowMs()
    val started = controller.startRescanAsync(forceReparse = forceReparse, notifyEvenIfUnchanged = true)
    if (!started) {
        return buildCliScanReply(controller, changed = false, inProgress = false)
    }
    printProgressIfMilestone(controller.scanState.value)

    var changed = false
    var timedOutBudget = false
    while (controller.scanner.hasActiveScan) {
        currentCoroutineContext().ensureActive()
        if (offlineNowMs() - startedAtMs >= CLI_SCAN_BUDGET_MS) {
            controller.scanner.flushPendingUpserts()
            timedOutBudget = true
            break
        }
        val step = controller.advanceBackgroundScanStep(maxFilesPerStep = CLI_STEP_PARSE_LIMIT)
        printProgressIfMilestone(controller.scanState.value)
        if (step.completed) {
            changed = step.catalogChanged
            break
        }
    }
    return buildCliScanReply(controller, changed = changed || timedOutBudget, inProgress = timedOutBudget)
}

private suspend fun buildCliScanReply(
    controller: OfflineLibraryController,
    changed: Boolean,
    inProgress: Boolean,
): CliScanReply {
    val finalState = controller.scanState.value
    val tracksCount = controller.database.trackCount().toInt()
    val albumsCount = controller.database.albumCount().toInt()
    val artistsCount = controller.database.artistCount().toInt()
    return CliScanReply(
        changed = changed,
        scannedFiles = finalState.scannedFiles,
        totalFiles = finalState.totalFiles,
        tracks = tracksCount,
        albums = albumsCount,
        artists = artistsCount,
        inProgress = inProgress,
        error = finalState.lastError,
    )
}

private suspend fun CliExecutionScope.handleStats(
    controller: OfflineLibraryController,
): CliCommandResult {
    controller.loadState()
    val roots = controller.roots.value
    val tracks = controller.database.loadAllTracks()
    val albumsCount = controller.database.albumCount().toInt()
    val artistsCount = controller.database.artistCount().toInt()
    val playlists = controller.database.listPlaylists()
    val liked = controller.database.listLikedTrackIds()
    val taxonomies = OfflineDatabase.summarizeGenresAndOrigins(tracks)
    val lossless = tracks.count { controller.isLosslessCodec(it.codec) }
    val stats = CliStatsReply(
        folders = roots.size,
        tracks = tracks.size,
        albums = albumsCount,
        artists = artistsCount,
        playlists = playlists.size,
        likedTracks = liked.size,
        genres = taxonomies.genres.size,
        losslessTracks = lossless,
    )
    println("Folders:   ${stats.folders}")
    println("Tracks:    ${stats.tracks} (${stats.losslessTracks} lossless)")
    println("Albums:    ${stats.albums}")
    println("Artists:   ${stats.artists}")
    println("Playlists: ${stats.playlists} (+ ${stats.likedTracks} liked)")
    println("Genres:    ${stats.genres}")
    return CliCommandResult(
        exitCode = 0,
        dataJson = OfflineCliJson.encodeToString(stats),
    )
}

private suspend fun CliExecutionScope.handlePlaylists(
    controller: OfflineLibraryController,
    args: CliArgs,
): CliCommandResult {
    controller.loadState()
    return when (args.arg(0)?.lowercase() ?: "list") {
        "list", "ls" -> listCliPlaylists(controller)
        "create", "new", "add" -> createCliPlaylist(controller, args)
        "delete", "rm", "remove" -> deleteCliPlaylist(controller, args)
        else -> CliCommandResult(
            exitCode = 1,
            message = "Unknown action '${args.arg(0)}'. Use list, create, or delete.",
        )
    }
}

private suspend fun CliExecutionScope.listCliPlaylists(
    controller: OfflineLibraryController,
): CliCommandResult {
    val likedCount = controller.database.listLikedTrackIds().size
    val userPlaylists = controller.database.listPlaylists()
    val items = buildList {
        if (likedCount > 0) {
            add(CliPlaylistInfo(LIKED_PLAYLIST_ID, "Liked Songs", null, likedCount, editable = false))
        }
        for (pl in userPlaylists) {
            add(
                CliPlaylistInfo(
                    id = pl.id,
                    title = pl.title,
                    description = controller.formatPlaylistDescription(pl),
                    trackCount = pl.trackIds.size,
                    editable = !pl.isExternal,
                    external = pl.isExternal,
                    sourcePath = pl.externalSource?.relativePath,
                ),
            )
        }
    }
    if (items.isEmpty()) {
        println("No playlists yet.")
    } else {
        for (item in items) {
            val tag = if (item.external) " [external]" else ""
            println("${item.title} (${item.trackCount} tracks)$tag [${item.id}]")
        }
    }
    return CliCommandResult(exitCode = 0, dataJson = OfflineCliJson.encodeToString(items))
}

private suspend fun CliExecutionScope.createCliPlaylist(
    controller: OfflineLibraryController,
    args: CliArgs,
): CliCommandResult {
    val title = args.arg(1)?.trim()?.takeIf(String::isNotEmpty)
        ?: prompt("Playlist title")?.trim()?.takeIf(String::isNotEmpty)
        ?: return CliCommandResult(exitCode = 1, message = "Cancelled")
    val description = args.option("description")
    val created = controller.database.createPlaylist(title, description)
    val info = CliPlaylistInfo(created.id, created.title, created.description, 0, editable = true)
    println("Created playlist '${created.title}' [${created.id}]")
    return CliCommandResult(exitCode = 0, dataJson = OfflineCliJson.encodeToString(info))
}

private suspend fun CliExecutionScope.deleteCliPlaylist(
    controller: OfflineLibraryController,
    args: CliArgs,
): CliCommandResult {
    val allPlaylists = controller.database.listPlaylists()
    val editablePlaylists = allPlaylists.filterNot { it.isExternal }
    val query = args.arg(1)?.trim()?.takeIf(String::isNotEmpty)
    if (query == null && editablePlaylists.isEmpty()) {
        println("No editable playlists.")
        return CliCommandResult(exitCode = 0)
    }
    val target = if (query != null) {
        val matched = allPlaylists.firstOrNull { it.id == query || it.title.equals(query, ignoreCase = true) }
            ?: return CliCommandResult(exitCode = 1, message = "Playlist not found: $query")
        val ext = matched.externalSource
        if (ext != null) {
            return CliCommandResult(
                exitCode = 1,
                message = "External .${ext.format} playlists are managed on disk and cannot be deleted yet.",
            )
        }
        matched
    } else {
        val options = editablePlaylists.map { pl ->
            CliChoiceOption(id = pl.id, label = pl.title, detail = "${pl.trackIds.size} tracks")
        }
        val picked = choose("Select playlist to delete", options)
            ?: return CliCommandResult(exitCode = 1, message = "Cancelled")
        editablePlaylists.firstOrNull { it.id == picked }
            ?: return CliCommandResult(exitCode = 1, message = "Playlist not found")
    }
    if (!args.flag("yes")) {
        val ok = confirm("Delete playlist '${target.title}'?", default = false)
        if (!ok) return CliCommandResult(exitCode = 1, message = "Cancelled")
    }
    controller.database.deletePlaylist(target.id)
    return CliCommandResult(
        exitCode = 0,
        message = "Deleted playlist '${target.title}'",
        dataJson = OfflineCliJson.encodeToString(
            CliPlaylistInfo(target.id, target.title, target.description, target.trackIds.size, editable = true),
        ),
    )
}

private const val CUSTOM_PATH_CHOICE = "__custom_path__"
private const val CLI_SCAN_BUDGET_MS = 30_000L
private const val CLI_STEP_PARSE_LIMIT = 12
