package dev.brahmkshatriya.echo.app.cli

import dev.brahmkshatriya.echo.app.extensions.ECHO_CLI_COMMAND
import dev.brahmkshatriya.echo.app.ui.player.song.lyrics.formatLyricsAttribution
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.ktui.style.TuiColor
import dev.brahmkshatriya.ktui.style.TuiStyle
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
private data class CliMediaSummary(
    val index: Int,
    val type: String,
    val id: String,
    val title: String,
    val subtitle: String? = null,
)

@Serializable
private data class CliChapterSummary(
    val title: String,
    val startMs: Long,
    val endMs: Long? = null,
    val skipBehavior: String,
)

@Serializable
private data class CliSubtitleSummary(
    val id: String,
    val label: String,
    val mimeType: String? = null,
)

internal suspend fun handleMediaSubcommand(
    ctx: CliRuntimeContext,
    cmd: String,
    args: List<String>,
): Int = when (cmd) {
    "home" -> cmdBrowseFeed(ctx, isLibrary = false, tabArg = args.firstOrNull())
    "library" -> cmdBrowseFeed(ctx, isLibrary = true, tabArg = args.firstOrNull())
    "search" -> cmdSearch(ctx, args)
    "info" -> cmdInfo(ctx)
    "lyrics" -> cmdLyrics(ctx)
    "chapters" -> cmdChapters(ctx)
    "subtitles" -> cmdSubtitles(ctx)
    "like" -> cmdToggleAction(ctx, "like", args)
    "save" -> cmdToggleAction(ctx, "save", args)
    "follow" -> cmdToggleAction(ctx, "follow", args)
    "playlist" -> cmdPlaylist(ctx, args)
    else -> 2
}

private suspend fun cmdBrowseFeed(
    ctx: CliRuntimeContext,
    isLibrary: Boolean,
    tabArg: String?,
): Int {
    val ext = ctx.resolveTargetExtension()
    val handle = ext?.handle
    val cap = if (isLibrary) Capability.LibraryFeed else Capability.HomeFeed
    if (ext == null || handle == null || cap !in ext.capabilities) {
        ctx.console.error("${ext?.name ?: "Active extension"} doesn't have a ${if (isLibrary) "library" else "home"} feed.")
        return 1
    }
    val tabs = runCatchingNonCancellation {
        if (isLibrary) handle.libraryTabs() else handle.homeTabs()
    }.getOrDefault(emptyList())
    val selectedTab = if (tabArg != null) {
        tabs.firstOrNull { it.id.equals(tabArg, ignoreCase = true) || it.title.equals(tabArg, ignoreCase = true) }
    } else {
        tabs.firstOrNull()
    }
    val page = runCatchingNonCancellation {
        if (isLibrary) handle.libraryPage(selectedTab, null) else handle.homePage(selectedTab, null)
    }.getOrElse { err ->
        ctx.console.error("Failed to load feed: ${err.message ?: err}")
        return 1
    }
    renderFeedItems(ctx, ext.name, page.items)
    return 0
}

private suspend fun cmdSearch(ctx: CliRuntimeContext, args: List<String>): Int {
    val playFirst = args.any { it == "--play" || it == "-p" }
    val query = args.filterNot { it == "--play" || it == "-p" }.joinToString(" ").trim()
    if (query.isEmpty()) {
        ctx.console.error("Usage: $ECHO_CLI_COMMAND search <query> [--play]")
        return 2
    }
    val ext = ctx.resolveTargetExtension()
    val handle = ext?.handle
    if (ext == null || handle == null || Capability.SearchFeed !in ext.capabilities) {
        ctx.console.error("${ext?.name ?: "Active extension"} can't search.")
        return 1
    }
    val page = runCatchingNonCancellation { handle.searchResults(query, null, null) }.getOrElse { err ->
        ctx.console.error("Search failed: ${err.message ?: err}")
        return 1
    }
    val items = extractPlayableMediaItems(page.items)
    if (playFirst && items.isNotEmpty()) {
        val firstItem = items.first()
        val priorErrorIds = snapshotPendingErrorIds(ctx)
        ctx.client.playMediaItem(ext.id, firstItem, shuffle = false).onFailure { err ->
            ctx.console.error("Playback failed: ${err.message ?: err}")
            return 1
        }
        val label = mediaItemLabel(firstItem)
        return finishPlayCommand(
            ctx = ctx,
            priorErrorIds = priorErrorIds,
            noWait = false,
            humanMessage = "Playing '$label' from ${ext.name}.",
            jsonExtra = mapOf("extensionId" to ext.id, "item" to label),
            jsonAction = "search_play",
        )
    }
    renderMediaList(ctx, "Search '$query' (${ext.name})", items)
    return 0
}

private suspend fun cmdInfo(ctx: CliRuntimeContext): Int {
    ctx.refreshStatusFromCore()
    val media = ctx.currentMedia
    if (media == null) {
        ctx.console.error("Nothing playing.")
        return 1
    }
    if (ctx.options.json) {
        ctx.console.println(CliOutputJson.encodeToString(media))
        return 0
    }
    ctx.console.println(ctx.console.styled(media.title, TuiStyle(fg = TuiColor.Cyan, bold = true)))
    if (media.artist.isNotBlank()) ctx.console.println("Artist:    ${media.artist}")
    if (media.album.isNotBlank()) ctx.console.println("Album:     ${media.album}")
    media.extensionId?.let { ctx.console.println("Extension: $it") }
    ctx.console.println("Kind:      ${media.kind}")
    media.durationMs?.let { ctx.console.println("Duration:  ${formatDurationMs(it)}") }
    ctx.playback.activeAudioInfo?.let { audio ->
        val parts = listOfNotNull(
            audio.codec,
            audio.bitrateBps?.let { "${it / 1000} kbps" },
            audio.sampleRateHz?.let { "$it Hz" },
            audio.bitDepth?.let { "$it-bit" },
        )
        if (parts.isNotEmpty()) ctx.console.println("Stream:    ${parts.joinToString(" • ")}")
    }
    val subs = media.sourceTrack?.streamables?.filter { it.kind == Streamable.Kind.Subtitle }.orEmpty()
    if (subs.isNotEmpty()) {
        ctx.console.println("Subtitles: ${subs.joinToString(", ") { it.label ?: it.id }}")
    }
    return 0
}

private suspend fun cmdLyrics(ctx: CliRuntimeContext): Int {
    ctx.refreshStatusFromCore()
    val media = ctx.currentMedia
    val track = media?.sourceTrack
    if (media == null || track == null) {
        ctx.console.error("Nothing playing.")
        return 1
    }
    val found = fetchFirstLyricsForTrack(ctx, track)
    if (found == null) {
        ctx.console.error("No lyrics for '${track.title}'. Guess you're humming this one.")
        return 1
    }
    val raw = found.second
    val providerName = formatLyricsAttribution(raw.source, found.first)
    if (ctx.options.json) {
        ctx.console.println(CliOutputJson.encodeToString(raw))
        return 0
    }
    ctx.console.println(ctx.console.styled("${raw.title} ($providerName)", TuiStyle(fg = TuiColor.Cyan, bold = true)))
    when (val content = raw.content) {
        is Lyrics.Simple -> ctx.console.println(content.text)
        is Lyrics.Line -> {
            for (line in content.lines) {
                ctx.console.println("[${formatDurationMs(line.startMs)}] ${line.text}")
            }
        }
        is Lyrics.Word -> {
            for (line in content.lines) {
                val text = line.tokens.joinToString("") { it.text + it.trailingSpace }
                ctx.console.println("[${formatDurationMs(line.startMs)}] $text")
            }
        }
        null -> ctx.console.println("(Empty lyrics)")
    }
    return 0
}

internal suspend fun fetchFirstLyricsForTrack(
    ctx: CliRuntimeContext,
    track: Track,
): Pair<String, Lyrics>? {
    val candidates = ctx.extensions.extensions.filter { ext ->
        ext.enabled && ext.handle != null && Capability.LyricsForTrack in ext.capabilities
    }
    for (ext in candidates) {
        val handle = ext.handle ?: continue
        val page = runCatchingNonCancellation { handle.lyricsForTrack(track, null) }.getOrNull() ?: continue
        val first = page.items.firstOrNull() ?: continue
        val resolved = if (first.content != null) {
            first
        } else {
            runCatchingNonCancellation { handle.loadLyrics(first) }.getOrDefault(first)
        }
        if (resolved.content != null) return ext.name to resolved
    }
    return null
}

private suspend fun cmdChapters(ctx: CliRuntimeContext): Int {
    ctx.refreshStatusFromCore()
    val media = ctx.currentMedia
    val extId = media?.extensionId
    val track = media?.sourceTrack
    val handle = extId?.let { ctx.extensions.get(it)?.handle }
    if (track == null || handle == null || Capability.TrackChapters !in handle.capabilities) {
        ctx.console.error("No chapters here.")
        return 1
    }
    val chapters = runCatchingNonCancellation { handle.loadTrackChapters(track) }.getOrDefault(emptyList())
    val summaries = chapters.map {
        CliChapterSummary(it.name, it.startMs, it.endMs, it.skip.name)
    }
    if (ctx.options.json) {
        ctx.console.println(CliOutputJson.encodeToString(summaries))
        return 0
    }
    if (summaries.isEmpty()) {
        ctx.console.println("No chapters for '${track.title}'.")
        return 0
    }
    ctx.console.printTable(
        headers = listOf("Start", "End", "Title", "Skip"),
        rows = summaries.map { ch ->
            listOf(
                formatDurationMs(ch.startMs),
                ch.endMs?.let(::formatDurationMs) ?: "--:--",
                ch.title,
                ch.skipBehavior,
            )
        },
    )
    return 0
}

private suspend fun cmdSubtitles(ctx: CliRuntimeContext): Int {
    ctx.refreshStatusFromCore()
    val track = ctx.currentMedia?.sourceTrack
    if (track == null) {
        ctx.console.error("Nothing playing.")
        return 1
    }
    val subs = track.streamables
        .filter { it.kind == Streamable.Kind.Subtitle }
        .map { CliSubtitleSummary(it.id, it.label ?: it.id, it.mimeType) }
    if (ctx.options.json) {
        ctx.console.println(CliOutputJson.encodeToString(subs))
        return 0
    }
    if (subs.isEmpty()) {
        ctx.console.println("No subtitles for '${track.title}'.")
        return 0
    }
    ctx.console.printTable(
        headers = listOf("ID", "Label", "MIME"),
        rows = subs.map { listOf(it.id, it.label, it.mimeType ?: "-") },
    )
    return 0
}

private suspend fun cmdToggleAction(
    ctx: CliRuntimeContext,
    action: String,
    args: List<String>,
): Int {
    ctx.refreshStatusFromCore()
    val media = ctx.currentMedia
    val extId = media?.extensionId
    val track = media?.sourceTrack
    val handle = extId?.let { ctx.extensions.get(it)?.handle }
    if (track == null || handle == null) {
        ctx.console.error("No extension track playing.")
        return 1
    }
    val explicit = when (args.firstOrNull()?.lowercase()) {
        "on", "true", "1" -> true
        "off", "false", "0" -> false
        else -> null
    }
    return runCatchingNonCancellation {
        when (action) {
            "like" -> {
                val target = explicit ?: !handle.isLiked(track)
                handle.setLiked(track, target)
                if (ctx.options.json) ctx.emitJsonOk("like", mapOf("liked" to target, "title" to track.title))
                else ctx.console.println("${if (target) "Liked" else "Unliked"} '${track.title}'.")
            }
            "save" -> {
                val target = explicit ?: !handle.isSaved(track)
                handle.setSaved(track, target)
                if (ctx.options.json) ctx.emitJsonOk("save", mapOf("saved" to target, "title" to track.title))
                else ctx.console.println("${if (target) "Saved" else "Removed"} '${track.title}'.")
            }
            "follow" -> {
                val artist = track.artists.firstOrNull() ?: error("Track has no primary artist")
                val target = explicit ?: !handle.isFollowing(artist)
                handle.setFollowing(artist, target)
                if (ctx.options.json) ctx.emitJsonOk("follow", mapOf("following" to target, "artist" to artist.name))
                else ctx.console.println("${if (target) "Followed" else "Unfollowed"} '${artist.name}'.")
            }
        }
        0
    }.getOrElse { err ->
        ctx.console.error("Action '$action' failed: ${err.message ?: err}")
        1
    }
}

private suspend fun cmdPlaylist(ctx: CliRuntimeContext, args: List<String>): Int {
    val ext = ctx.resolveTargetExtension()
    val handle = ext?.handle
    if (ext == null || handle == null) {
        ctx.console.error("No extension picked.")
        return 1
    }
    val sub = args.firstOrNull()?.lowercase() ?: "list"
    return when (sub) {
        "list", "ls" -> {
            if (Capability.PlaylistEdit !in ext.capabilities) {
                return cmdBrowseFeed(ctx, isLibrary = true, tabArg = "playlists")
            }
            val list = runCatchingNonCancellation { handle.editablePlaylists(null) }.getOrElse { err ->
                ctx.console.error("Failed to list playlists: ${err.message ?: err}")
                return 1
            }
            renderMediaList(ctx, "Playlists (${ext.name})", list.map { it.first })
            0
        }
        "create", "new" -> {
            if (Capability.PlaylistEdit !in ext.capabilities) {
                ctx.console.error("${ext.name} can't create playlists.")
                return 1
            }
            val title = args.drop(1).joinToString(" ").trim().ifEmpty {
                ctx.console.prompt("Playlist title")?.trim().orEmpty()
            }
            if (title.isEmpty()) {
                ctx.console.error("Playlist title required.")
                return 2
            }
            val created = runCatchingNonCancellation { handle.createPlaylist(title, null) }.getOrElse { err ->
                ctx.console.error("Create failed: ${err.message ?: err}")
                return 1
            }
            if (ctx.options.json) {
                ctx.console.println(CliOutputJson.encodeToString(created))
            } else {
                ctx.console.println("Created playlist '${created.title}' [${created.id}].")
            }
            0
        }
        "delete", "rm" -> {
            if (Capability.PlaylistEdit !in ext.capabilities) {
                ctx.console.error("${ext.name} can't delete playlists.")
                return 1
            }
            val id = args.getOrNull(1)?.trim()
            if (id.isNullOrEmpty()) {
                ctx.console.error("Usage: $ECHO_CLI_COMMAND playlist delete <playlist-id>")
                return 2
            }
            val list = runCatchingNonCancellation { handle.editablePlaylists(null) }.getOrDefault(emptyList())
            val target = list.firstOrNull { it.first.id == id || it.first.title.equals(id, ignoreCase = true) }?.first
                ?: Playlist(id = id, title = id)
            runCatchingNonCancellation { handle.deletePlaylist(target) }.getOrElse { err ->
                ctx.console.error("Delete failed: ${err.message ?: err}")
                return 1
            }
            if (ctx.options.json) ctx.emitJsonOk("playlist_delete", mapOf("id" to target.id, "title" to target.title))
            else ctx.console.println("Deleted playlist '${target.title}'.")
            0
        }
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND playlist [list|create <title>|delete <id>]")
            2
        }
    }
}

private fun renderFeedItems(ctx: CliRuntimeContext, extName: String, feedItems: List<FeedItem>) {
    val entries = extractBrowseEntries(feedItems)
    val summaries = entries.mapIndexed { idx, entry ->
        when (entry) {
            is TuiBrowseEntry.Media -> mediaToSummary(idx + 1, entry.item)
            is TuiBrowseEntry.FeedLink -> CliMediaSummary(
                index = idx + 1,
                type = "Feed",
                id = entry.ref.id,
                title = entry.title,
                subtitle = entry.subtitle,
            )
            is TuiBrowseEntry.CustomBlock -> CliMediaSummary(
                index = idx + 1,
                type = "UI",
                id = entry.surfaceId ?: entry.id,
                title = entry.title,
                subtitle = entry.subtitle,
            )
        }
    }
    printMediaSummaries(ctx, extName, summaries)
}

private fun renderMediaList(ctx: CliRuntimeContext, heading: String, items: List<MediaItem>) {
    val summaries = items.mapIndexed { idx, item -> mediaToSummary(idx + 1, item) }
    printMediaSummaries(ctx, heading, summaries)
}

private fun mediaToSummary(index: Int, item: MediaItem): CliMediaSummary = when (item) {
    is Track -> CliMediaSummary(
        index = index,
        type = "Track",
        id = item.id,
        title = item.title,
        subtitle = item.artists.joinToString(", ") { it.name }.ifBlank { item.subtitle },
    )
    is Album -> CliMediaSummary(index, "Album", item.id, item.title, item.subtitle)
    is Artist -> CliMediaSummary(index, "Artist", item.id, item.name, item.subtitle)
    is Playlist -> CliMediaSummary(index, "Playlist", item.id, item.title, item.subtitle)
    is Radio -> CliMediaSummary(index, "Radio", item.id, item.title, item.subtitle)
}

private fun printMediaSummaries(ctx: CliRuntimeContext, heading: String, summaries: List<CliMediaSummary>) {
    if (ctx.options.json) {
        ctx.console.println(CliOutputJson.encodeToString(summaries))
        return
    }
    if (summaries.isEmpty()) {
        ctx.console.println("Nothing in $heading.")
        return
    }
    ctx.console.println(ctx.console.styled(heading, TuiStyle(fg = TuiColor.Cyan, bold = true)))
    ctx.console.printTable(
        headers = listOf("#", "Type", "Title", "Detail"),
        rows = summaries.take(50).map { listOf(it.index.toString(), it.type, it.title, it.subtitle ?: "") },
    )
}
