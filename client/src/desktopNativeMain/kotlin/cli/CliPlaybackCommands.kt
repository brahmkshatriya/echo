package dev.brahmkshatriya.echo.app.cli

import dev.brahmkshatriya.echo.app.extensions.ECHO_CLI_COMMAND
import dev.brahmkshatriya.echo.app.extensions.resolveDesktopLocalFilePath
import dev.brahmkshatriya.echo.app.playback.RepeatMode
import dev.brahmkshatriya.echo.core.CorePlaybackErrorDto
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import dev.brahmkshatriya.ktui.style.TuiColor
import dev.brahmkshatriya.ktui.style.TuiStyle
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

@Serializable
private data class CliStatusOutput(
    val playing: Boolean,
    val loading: Boolean,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val extensionId: String? = null,
    val kind: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volumePercent: Int = 100,
    val shuffle: Boolean = false,
    val repeatMode: String = "Off",
    val queueSize: Int = 0,
    val codec: String? = null,
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val daemonPid: Int = 0,
    val trayActive: Boolean = false,
)

@Serializable
private data class CliQueueItemOutput(
    val index: Int,
    val entryId: Int,
    val current: Boolean,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long? = null,
    val extensionId: String? = null,
)

internal suspend fun handlePlaybackSubcommand(
    ctx: CliRuntimeContext,
    cmd: String,
    args: List<String>,
): Int = when (cmd) {
    "play" -> cmdPlay(ctx, args)
    "pause" -> {
        ctx.client.pause()
        if (ctx.options.json) ctx.emitJsonOk("pause") else ctx.console.println("Paused.")
        0
    }
    "toggle" -> {
        ctx.client.togglePlayPause()
        ctx.refreshStatusFromCore()
        if (ctx.options.json) {
            ctx.emitJsonOk("toggle", mapOf("playing" to ctx.playback.isPlaying))
        } else {
            ctx.console.println(if (ctx.playback.isPlaying) "Playing." else "Paused.")
        }
        0
    }
    "stop" -> {
        ctx.client.pause()
        ctx.client.clearQueue()
        if (ctx.options.json) ctx.emitJsonOk("stop") else ctx.console.println("Stopped. Queue wiped.")
        0
    }
    "next" -> {
        ctx.client.next()
        if (ctx.options.json) ctx.emitJsonOk("next") else ctx.console.println("Next.")
        0
    }
    "prev", "previous" -> {
        ctx.client.previous()
        if (ctx.options.json) ctx.emitJsonOk("previous") else ctx.console.println("Previous.")
        0
    }
    "seek" -> cmdSeek(ctx, args)
    "volume", "vol" -> cmdVolume(ctx, args)
    "mute" -> cmdMute(ctx, args)
    "shuffle" -> cmdShuffle(ctx, args)
    "repeat" -> cmdRepeat(ctx, args)
    "status" -> cmdStatus(ctx)
    "queue" -> cmdQueue(ctx, args)
    "radio" -> cmdRadio(ctx)
    else -> 2
}

private const val PLAYBACK_START_WAIT_MS: Long = 10_000L
private const val PLAYBACK_START_POLL_MS: Long = 150L

internal sealed interface PlaybackStartWaitResult {
    data object Ready : PlaybackStartWaitResult
    data object TimedOut : PlaybackStartWaitResult
    data class Failed(val error: CorePlaybackErrorDto) : PlaybackStartWaitResult
}

private suspend fun cmdPlay(ctx: CliRuntimeContext, args: List<String>): Int {
    val noWait = args.any { it == "--no-wait" }
    val cleanArgs = args.filterNot { it == "--no-wait" }
    if (cleanArgs.isEmpty()) {
        ctx.keepCoreRunningOnExit = ctx.options.keepBackground != false
        ctx.client.play()
        if (ctx.options.json) ctx.emitJsonOk("play") else ctx.console.println("Playing.")
        return 0
    }
    val priorErrorIds = snapshotPendingErrorIds(ctx)
    val localPaths = cleanArgs.mapNotNull(::resolveDesktopLocalFilePath)
    if (localPaths.size == cleanArgs.size) {
        val ok = ctx.client.playLocalFilesSync(localPaths)
        if (!ok) {
            ctx.console.error("Could not play those files.")
            return 1
        }
        val fileWord = if (localPaths.size == 1) "file" else "files"
        return finishPlayCommand(
            ctx = ctx,
            priorErrorIds = priorErrorIds,
            noWait = noWait,
            humanMessage = "Playing ${localPaths.size} local $fileWord.",
            jsonExtra = mapOf("files" to localPaths.size),
        )
    }

    val target = cleanArgs.joinToString(" ").trim()
    if (isPlayableUrlTarget(target)) {
        return cmdPlayUrl(ctx, target, priorErrorIds, noWait)
    }

    return cmdSearchAndPlay(ctx, target, extensionId = null, priorErrorIds = priorErrorIds, noWait = noWait)
}

internal suspend fun snapshotPendingErrorIds(ctx: CliRuntimeContext): Set<Long> {
    ctx.refreshStatusFromCore()
    return ctx.playback.pendingErrors.mapTo(mutableSetOf()) { it.id }
}

internal suspend fun awaitPlaybackReady(
    ctx: CliRuntimeContext,
    priorErrorIds: Set<Long>,
): PlaybackStartWaitResult {
    val deadline = TimeSource.Monotonic.markNow() + PLAYBACK_START_WAIT_MS.milliseconds
    var settledIdleTicks = 0
    while (true) {
        ctx.refreshStatusFromCore()
        val newError = ctx.playback.pendingErrors.lastOrNull { it.id !in priorErrorIds }
        if (newError != null) return PlaybackStartWaitResult.Failed(newError)
        if (ctx.playback.isPlaying && !ctx.playback.isLoading) {
            return PlaybackStartWaitResult.Ready
        }
        if (!ctx.playback.isLoading && !ctx.playback.isPlaying) {
            settledIdleTicks++
            if (settledIdleTicks >= 3) return PlaybackStartWaitResult.Ready
        } else {
            settledIdleTicks = 0
        }
        if (deadline.hasPassedNow()) return PlaybackStartWaitResult.TimedOut
        delay(PLAYBACK_START_POLL_MS.milliseconds)
    }
}

internal suspend fun finishPlayCommand(
    ctx: CliRuntimeContext,
    priorErrorIds: Set<Long>,
    noWait: Boolean,
    humanMessage: String,
    jsonExtra: Map<String, Any?>,
    jsonAction: String = "play",
): Int {
    val outcome = if (noWait) {
        ctx.refreshStatusFromCore()
        PlaybackStartWaitResult.Ready
    } else {
        awaitPlaybackReady(ctx, priorErrorIds)
    }
    when (outcome) {
        is PlaybackStartWaitResult.Failed -> {
            ctx.keepCoreRunningOnExit = ctx.options.keepBackground == true
            val err = outcome.error
            val detail = err.details.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty()
            ctx.console.error("Playback failed: ${err.title}$detail")
            return 1
        }
        PlaybackStartWaitResult.TimedOut -> {
            ctx.keepCoreRunningOnExit = ctx.options.keepBackground == true
            ctx.console.error("Player took too long to start.")
            return 1
        }
        PlaybackStartWaitResult.Ready -> Unit
    }
    ctx.keepCoreRunningOnExit = ctx.options.keepBackground != false
    ctx.maybeOpenVideoWindowForCurrentTrack()
    if (ctx.options.json) {
        ctx.emitJsonOk(
            action = jsonAction,
            fields = jsonExtra + mapOf(
                "playing" to ctx.playback.isPlaying,
                "loading" to ctx.playback.isLoading,
                "codec" to ctx.playback.activeAudioInfo?.codec,
                "bitrateKbps" to ctx.playback.activeAudioInfo?.bitrateBps?.div(1000),
            ),
        )
    } else {
        ctx.console.println(humanMessage)
    }
    return 0
}

private fun isPlayableUrlTarget(target: String): Boolean {
    val schemeSep = target.indexOf("://")
    if (schemeSep <= 0 || target.any(Char::isWhitespace)) return false
    val scheme = target.substring(0, schemeSep)
    return scheme.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }
}

private suspend fun cmdPlayUrl(
    ctx: CliRuntimeContext,
    url: String,
    priorErrorIds: Set<Long>,
    noWait: Boolean,
): Int {
    val resolvedResult = ctx.client.handleIncomingUrl(url, allowFallbackAll = true)
    val resolved = resolvedResult.getOrElse { err ->
        ctx.console.error("Failed to open URL '$url': ${err.message ?: err}")
        return 1
    }
    if (resolved == null) {
        ctx.console.error("No extension knows what to do with: $url")
        return 1
    }
    return when (val target = resolved.target) {
        is DeepLinkTarget.Media -> playResolvedMedia(
            ctx = ctx,
            extensionId = resolved.extensionId,
            extensionName = resolved.extensionName,
            item = target.item,
            priorErrorIds = priorErrorIds,
            noWait = noWait,
        )
        is DeepLinkTarget.Feed -> playResolvedFeed(
            ctx = ctx,
            extensionId = resolved.extensionId,
            extensionName = resolved.extensionName,
            feed = target.ref,
            priorErrorIds = priorErrorIds,
            noWait = noWait,
        )
        is DeepLinkTarget.Search -> cmdSearchAndPlay(
            ctx = ctx,
            query = target.query,
            extensionId = resolved.extensionId,
            priorErrorIds = priorErrorIds,
            noWait = noWait,
        )
    }
}

private suspend fun playResolvedMedia(
    ctx: CliRuntimeContext,
    extensionId: String,
    extensionName: String,
    item: MediaItem,
    priorErrorIds: Set<Long>,
    noWait: Boolean,
): Int {
    val res = ctx.client.playMediaItem(extensionId, item, shuffle = false)
    val label = mediaItemLabel(item)
    return res.fold(
        onSuccess = {
            finishPlayCommand(
                ctx = ctx,
                priorErrorIds = priorErrorIds,
                noWait = noWait,
                humanMessage = "Playing '$label' from $extensionName.",
                jsonExtra = mapOf("extensionId" to extensionId, "item" to label),
            )
        },
        onFailure = { err ->
            ctx.console.error("Playback failed: ${err.message ?: err}")
            1
        },
    )
}

private suspend fun playResolvedFeed(
    ctx: CliRuntimeContext,
    extensionId: String,
    extensionName: String,
    feed: FeedRef,
    priorErrorIds: Set<Long>,
    noWait: Boolean,
): Int {
    val title = feed.title ?: extensionName
    val res = ctx.client.playFeedTracks(
        extensionId = extensionId,
        feed = feed,
        queueTitle = title,
        shuffle = false,
        activeQuery = null,
        source = null,
    )
    return res.fold(
        onSuccess = {
            finishPlayCommand(
                ctx = ctx,
                priorErrorIds = priorErrorIds,
                noWait = noWait,
                humanMessage = "Playing feed '$title' from $extensionName.",
                jsonExtra = mapOf("extensionId" to extensionId, "feed" to title),
            )
        },
        onFailure = { err ->
            ctx.console.error("Playback failed: ${err.message ?: err}")
            1
        },
    )
}

private suspend fun cmdSearchAndPlay(
    ctx: CliRuntimeContext,
    query: String,
    extensionId: String?,
    priorErrorIds: Set<Long>,
    noWait: Boolean,
): Int {
    val ext = if (extensionId != null) ctx.extensions.get(extensionId) else ctx.resolveTargetExtension()
    val handle = ext?.handle
    if (ext == null || handle == null || Capability.SearchFeed !in ext.capabilities) {
        ctx.console.error("Active extension can't search.")
        return 1
    }
    val page = runCatchingNonCancellation { handle.searchResults(query, null, null) }.getOrElse { err ->
        ctx.console.error("Search failed: ${err.message ?: err}")
        return 1
    }
    val firstPlayable = extractPlayableMediaItems(page.items).firstOrNull()
    if (firstPlayable == null) {
        ctx.console.error("Nothing playable for '$query' in ${ext.name}.")
        return 1
    }
    return playResolvedMedia(ctx, ext.id, ext.name, firstPlayable, priorErrorIds, noWait)
}

private suspend fun cmdSeek(ctx: CliRuntimeContext, args: List<String>): Int {
    val raw = args.firstOrNull()
    if (raw.isNullOrBlank()) {
        ctx.console.error("Usage: $ECHO_CLI_COMMAND seek <seconds|mm:ss|+10|-10>")
        return 2
    }
    ctx.refreshStatusFromCore()
    val entryId = ctx.playback.currentEntryId
    if (entryId < 0) {
        ctx.console.error("Nothing playing.")
        return 1
    }
    val target = parseSeekTargetMs(raw, ctx.positionMs, ctx.durationMs)
    if (target == null) {
        ctx.console.error("Bad seek time: $raw")
        return 2
    }
    ctx.client.seekTo(entryId, target.toFloat())
    if (ctx.options.json) {
        ctx.emitJsonOk("seek", mapOf("positionMs" to target))
    } else {
        ctx.console.println("Jumped to ${formatDurationMs(target)}.")
    }
    return 0
}

private suspend fun cmdVolume(ctx: CliRuntimeContext, args: List<String>): Int {
    ctx.refreshStatusFromCore()
    val currentPct = (ctx.playback.volume * 100f).roundToInt().coerceIn(0, 100)
    val arg = args.firstOrNull()?.trim()
    if (arg.isNullOrEmpty()) {
        if (ctx.options.json) {
            ctx.console.println("""{"volumePercent":$currentPct}""")
        } else {
            ctx.console.println("Volume: $currentPct%")
        }
        return 0
    }
    val nextPct = when {
        arg.startsWith("+") || arg.startsWith("-") -> {
            val delta = arg.removeSuffix("%").toIntOrNull() ?: return invalidVolume(ctx, arg)
            (currentPct + delta).coerceIn(0, 100)
        }
        else -> {
            val value = arg.removeSuffix("%").toIntOrNull() ?: return invalidVolume(ctx, arg)
            value.coerceIn(0, 100)
        }
    }
    ctx.client.setVolume(nextPct / 100f)
    if (ctx.options.json) {
        ctx.console.println("""{"volumePercent":$nextPct}""")
    } else {
        ctx.console.println("Volume: $nextPct%")
    }
    return 0
}

private fun invalidVolume(ctx: CliRuntimeContext, raw: String): Int {
    ctx.console.error("Bad volume '$raw'. Try 0..100 or +5/-5.")
    return 2
}

private suspend fun cmdMute(ctx: CliRuntimeContext, args: List<String>): Int {
    ctx.refreshStatusFromCore()
    val currentlyMuted = ctx.playback.volume <= 0.001f
    val wantMute = when (args.firstOrNull()?.lowercase()) {
        "on", "true", "1" -> true
        "off", "false", "0" -> false
        null, "toggle" -> !currentlyMuted
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND mute [on|off|toggle]")
            return 2
        }
    }
    val nextVol = if (wantMute) 0f else ctx.playback.lastAudibleVolume.coerceIn(0.1f, 1f)
    ctx.client.setVolume(nextVol)
    if (ctx.options.json) {
        ctx.emitJsonOk("mute", mapOf("muted" to wantMute, "volumePercent" to (nextVol * 100f).roundToInt()))
    } else {
        ctx.console.println(if (wantMute) "Muted." else "Unmuted (${(nextVol * 100f).roundToInt()}%).")
    }
    return 0
}

private suspend fun cmdShuffle(ctx: CliRuntimeContext, args: List<String>): Int {
    ctx.refreshStatusFromCore()
    val currentQueue = ctx.playback.queues.firstOrNull { q ->
        q.entries.any { it.id == ctx.playback.currentEntryId }
    } ?: ctx.playback.queues.firstOrNull()
    val currentEnabled = currentQueue?.shuffleEnabled == true
    val next = when (args.firstOrNull()?.lowercase()) {
        "on", "true", "1" -> true
        "off", "false", "0" -> false
        null, "toggle" -> !currentEnabled
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND shuffle [on|off|toggle]")
            return 2
        }
    }
    ctx.client.setShuffle(next, ctx.playback.currentEntryId)
    if (ctx.options.json) {
        ctx.emitJsonOk("shuffle", mapOf("enabled" to next))
    } else {
        ctx.console.println("Shuffle: ${if (next) "ON" else "OFF"}")
    }
    return 0
}

private suspend fun cmdRepeat(ctx: CliRuntimeContext, args: List<String>): Int {
    val mode = when (args.firstOrNull()?.lowercase()) {
        "off", "none" -> RepeatMode.Off
        "all", "queue" -> RepeatMode.All
        "one", "track" -> RepeatMode.One
        null -> {
            ctx.refreshStatusFromCore()
            val activeQueue = ctx.playback.queues.firstOrNull { q ->
                q.entries.any { it.id == ctx.playback.currentEntryId }
            } ?: ctx.playback.queues.firstOrNull()
            val cur = activeQueue?.repeatMode ?: RepeatMode.Off.name
            if (ctx.options.json) {
                ctx.console.println("""{"repeatMode":"$cur"}""")
            } else {
                ctx.console.println("Repeat: $cur")
            }
            return 0
        }
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND repeat [off|all|one]")
            return 2
        }
    }
    ctx.client.setRepeatMode(mode)
    if (ctx.options.json) ctx.emitJsonOk("repeat", mapOf("repeatMode" to mode.name))
    else ctx.console.println("Repeat: ${mode.name}")
    return 0
}

private suspend fun cmdStatus(ctx: CliRuntimeContext): Int {
    val runtimeStatus = ctx.client.getRuntimeStatus()
    val snap = runtimeStatus.playback
    val entry = snap.queues.asSequence().flatMap { it.entries.asSequence() }
        .firstOrNull { it.id == snap.currentEntryId }
    val media = entry?.media
    val activeQueue = snap.queues.firstOrNull { q -> q.entries.any { it.id == snap.currentEntryId } }
        ?: snap.queues.firstOrNull()
    val out = CliStatusOutput(
        playing = snap.isPlaying,
        loading = snap.isLoading,
        title = media?.title,
        artist = media?.artist?.takeIf(String::isNotBlank),
        album = media?.album?.takeIf(String::isNotBlank),
        extensionId = media?.extensionId,
        kind = media?.kind,
        positionMs = snap.positionMs,
        durationMs = snap.durationMs,
        volumePercent = (snap.volume * 100f).roundToInt().coerceIn(0, 100),
        shuffle = activeQueue?.shuffleEnabled == true,
        repeatMode = activeQueue?.repeatMode ?: RepeatMode.Off.name,
        queueSize = snap.queues.sumOf { it.entries.size },
        codec = snap.activeAudioInfo?.codec,
        bitrateKbps = snap.activeAudioInfo?.bitrateBps?.div(1000),
        sampleRateHz = snap.activeAudioInfo?.sampleRateHz,
        daemonPid = runtimeStatus.pid,
        trayActive = runtimeStatus.trayActive,
    )
    if (ctx.options.json) {
        ctx.console.println(CliOutputJson.encodeToString(out))
        return 0
    }
    val stateLabel = when {
        out.loading -> "Loading"
        out.playing -> "Playing"
        out.title != null -> "Paused"
        else -> "Idle"
    }
    ctx.console.println(ctx.console.styled("State: $stateLabel", TuiStyle(fg = TuiColor.Cyan, bold = true)))
    if (out.title != null) {
        val by = out.artist?.let { " - $it" }.orEmpty()
        ctx.console.println("Track:  ${out.title}$by")
        out.album?.let { ctx.console.println("Album:  $it") }
        ctx.console.println("Time:   ${formatDurationMs(out.positionMs)} / ${formatDurationMs(out.durationMs)}")
        val audioParts = listOfNotNull(
            out.codec,
            out.bitrateKbps?.let { "${it}kbps" },
            out.sampleRateHz?.let { "${it / 1000.0}kHz" },
        )
        if (audioParts.isNotEmpty()) {
            ctx.console.println("Audio:  ${audioParts.joinToString(" • ")}")
        }
    }
    ctx.console.println(
        "Volume: ${out.volumePercent}% | Shuffle: ${if (out.shuffle) "ON" else "OFF"} | Repeat: ${out.repeatMode} | Queue: ${out.queueSize}",
    )
    return 0
}

private suspend fun cmdQueue(ctx: CliRuntimeContext, args: List<String>): Int {
    ctx.refreshStatusFromCore()
    val sub = args.firstOrNull()?.lowercase() ?: "list"
    val allEntries = ctx.playback.queues.flatMap { it.entries }
    return when (sub) {
        "list", "ls" -> {
            val items = allEntries.mapIndexed { idx, e ->
                CliQueueItemOutput(
                    index = idx + 1,
                    entryId = e.id,
                    current = e.id == ctx.playback.currentEntryId,
                    title = e.media.title,
                    artist = e.media.artist,
                    album = e.media.album,
                    durationMs = e.media.durationMs,
                    extensionId = e.media.extensionId,
                )
            }
            if (ctx.options.json) {
                ctx.console.println(CliOutputJson.encodeToString(items))
            } else if (items.isEmpty()) {
                ctx.console.println("Queue is empty. Too quiet in here.")
            } else {
                ctx.console.printTable(
                    headers = listOf("#", "Title", "Artist", "Duration"),
                    rows = items.map { item ->
                        val marker = if (item.current) "▶ ${item.index}" else "  ${item.index}"
                        listOf(
                            marker,
                            item.title,
                            item.artist,
                            item.durationMs?.let(::formatDurationMs) ?: "--:--",
                        )
                    },
                )
            }
            0
        }
        "play", "jump" -> {
            val idx = args.getOrNull(1)?.toIntOrNull()
            val entry = idx?.let { allEntries.getOrNull(it - 1) }
            if (entry == null) {
                val msg = if (allEntries.isEmpty()) "Queue is empty." else "Pick a track between 1 and ${allEntries.size}."
                ctx.console.error(msg)
                return 2
            }
            ctx.keepCoreRunningOnExit = ctx.options.keepBackground != false
            ctx.client.selectEntry(entry.id)
            if (ctx.options.json) {
                ctx.emitJsonOk("queue_play", mapOf("index" to idx, "title" to entry.media.title))
            } else {
                ctx.console.println("Playing #$idx: ${entry.media.title}")
            }
            0
        }
        "clear" -> {
            ctx.client.clearQueue()
            if (ctx.options.json) ctx.emitJsonOk("queue_clear") else ctx.console.println("Queue cleared.")
            0
        }
        else -> {
            ctx.console.error("Usage: $ECHO_CLI_COMMAND queue [list|play <index>|clear]")
            2
        }
    }
}

private suspend fun cmdRadio(ctx: CliRuntimeContext): Int {
    ctx.refreshStatusFromCore()
    val media = ctx.currentMedia
    val extId = media?.extensionId
    val track = media?.sourceTrack
    if (extId == null || track == null) {
        ctx.console.error("Play an extension track first to start radio.")
        return 1
    }
    ctx.keepCoreRunningOnExit = ctx.options.keepBackground != false
    val res = ctx.client.startRadio(extId, track, null, shuffle = false)
    return res.fold(
        onSuccess = {
            if (ctx.options.json) ctx.emitJsonOk("radio", mapOf("seed" to track.title))
            else ctx.console.println("Started radio from '${track.title}'.")
            0
        },
        onFailure = { err ->
            ctx.console.error("Failed to start radio: ${err.message ?: err}")
            1
        },
    )
}

internal fun extractPlayableMediaItems(feedItems: List<FeedItem>): List<MediaItem> {
    val out = mutableListOf<MediaItem>()
    for (item in feedItems) {
        when (item) {
            is FeedItem.Section -> {
                for (card in item.items) {
                    if (card is FeedItem.Media) out.add(card.item)
                }
            }
            is FeedItem.Media -> out.add(item.item)
            is FeedItem.Category,
            is FeedItem.Header,
            is FeedItem.Custom,
            -> Unit
        }
    }
    return out
}

internal fun mediaItemLabel(item: MediaItem): String = when (item) {
    is Track -> listOfNotNull(
        item.title,
        item.artists.joinToString(", ") { it.name }.takeIf(String::isNotBlank),
    ).joinToString(" - ")
    is Album -> item.title
    is Artist -> item.name
    is Playlist -> item.title
    is Radio -> item.title
}
