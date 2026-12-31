package dev.brahmkshatriya.echo.app.playback

import dev.brahmkshatriya.echo.app.platform.EchoLogLevel
import dev.brahmkshatriya.echo.app.platform.echoPlatformLog
import dev.brahmkshatriya.kmedianotification.KMediaNotification
import dev.brahmkshatriya.kmedianotification.MediaAction
import dev.brahmkshatriya.kmedianotification.MediaArtwork
import dev.brahmkshatriya.kmedianotification.MediaButton
import dev.brahmkshatriya.kmedianotification.MediaKind as NotificationMediaKind
import dev.brahmkshatriya.kmedianotification.MediaPlatform
import dev.brahmkshatriya.kmedianotification.MediaResumptionResult
import dev.brahmkshatriya.kmedianotification.MediaSessionEvent
import dev.brahmkshatriya.kmedianotification.MediaSessionState
import dev.brahmkshatriya.kmedianotification.NowPlayingItem
import dev.brahmkshatriya.kmedianotification.PlaybackPhase
import dev.brahmkshatriya.kmedianotification.PlaybackState
import dev.brahmkshatriya.kmedianotification.PositionSample
import dev.brahmkshatriya.kmedianotification.RepeatMode as NotificationRepeatMode
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val RESUMPTION_ARTWORK_TIMEOUT_MS = 3_000L
private const val POSITION_DRIFT_REPUBLISH_MS = 1_500L

private val notificationButtons =
    listOf(
        MediaButton.Previous,
        MediaButton.PlayPause,
        MediaButton.Standard(MediaAction.Next, showWhenUnavailable = true),
        MediaButton.Repeat,
        MediaButton.Like,
    )

/** The only translation between Echo's playback/queue models and OS media sessions. */
class MediaNotificationAdapter(
    private val player: PlayerSession,
    platform: MediaPlatform,
    private val loadArtwork: suspend (String) -> MediaArtwork,
) : SystemMediaSession {
    override val notification =
        KMediaNotification.create(platform, player.scope, "echo", "Echo") {
            onPlay {
                if (!player.hasQueue) {
                    resumePlayback()
                } else {
                    player.play()
                }
            }
            onPause(player::pause)
            onTogglePlayPause {
                if (!player.isPlaying && !player.hasQueue) {
                    resumePlayback()
                } else {
                    player.togglePlayPause()
                }
            }
            onStop(player::clearQueue)
            onNext(player::next)
            onPrevious(player::previous)
            onSeekTo { request ->
                player.seekTo(
                    request.position.inWholeMilliseconds.toFloat(),
                    request.entryId?.toIntOrNull() ?: player.currentEntryId,
                )
            }
            onSeekBy { request ->
                player.activeTimeline?.second?.let { timeline ->
                    val target =
                        (timeline.livePositionMs() + request.offset.inWholeMilliseconds).coerceIn(
                            0f,
                            timeline.durationMs.takeIf { it > 0f } ?: Float.MAX_VALUE,
                        )
                    player.seekTo(target, request.entryId?.toIntOrNull() ?: player.currentEntryId)
                }
            }
            onSkipToEntry { it.toIntOrNull()?.let(player::selectEntry) }
            onSetVolume { player.setVolume(sliderPositionToVolume(it.toFloat())) }
            onSetLiked { request ->
                val entryId = request.entryId?.toIntOrNull() ?: player.currentEntryId
                player.setFavourite(entryId, request.liked)
            }
            onSetShuffle(player::setShuffle)
            onSetRepeatMode {
                player.repeatMode =
                    when (it) {
                        NotificationRepeatMode.Off -> RepeatMode.Off
                        NotificationRepeatMode.All -> RepeatMode.All
                        NotificationRepeatMode.One -> RepeatMode.One
                    }
            }
            onPlaybackResumption(::handlePlaybackResumption)
        }
    private var previous: SystemMediaState? = null
    private var playback = PlaybackState()
    private var discontinuity = 0L
    private var queueItems: List<NowPlayingItem> = emptyList()
    private var lastReportedNotificationErrorKey: String? = null
    private val artworkRequest =
        NotificationArtworkRequest(
            scope = player.scope,
            load = loadArtwork,
            onLoaded = { source, loaded ->
                if (previous?.media?.artworkUri == source) {
                    val current = notification.state.value
                    current.item?.let { item ->
                        // A metadata-only update retains the existing playback clock sample.
                        notification.publish(current.copy(item = item.copy(artwork = loaded)))
                    }
                }
            },
            onError = { err ->
                echoPlatformLog(
                    EchoLogLevel.Warn,
                    "EchoMedia",
                    "Failed to load notification artwork: ${err.message}",
                    err,
                )
            },
        )

    init {
        player.scope.launch {
            notification.events.collect { event ->
                if (event is MediaSessionEvent.Error) {
                    val causeSummary = event.cause.message?.trim().orEmpty()
                    val dedupKey = "${event.operation}|$causeSummary"
                    if (dedupKey == lastReportedNotificationErrorKey) return@collect
                    lastReportedNotificationErrorKey = dedupKey
                    player.reportError(
                        title = "System media controls: ${event.operation}",
                        error = event.cause,
                        entryId = null,
                        extensionId = null,
                        header = "System Media Controls",
                    )
                }
            }
        }
    }

    override fun activate() = notification.activate()

    private suspend fun resumePlayback() {
        player.onPlaybackResumption?.invoke(true)?.let { }
    }

    private suspend fun handlePlaybackResumption(forPlayback: Boolean): MediaResumptionResult? {
        val snapshot = player.onPlaybackResumption?.invoke(forPlayback) ?: return null
        if (snapshot.items.isEmpty()) return null
        val startIndex = snapshot.startIndex.coerceIn(0, snapshot.items.lastIndex)
        val startPosition = snapshot.startPositionMs.coerceAtLeast(0L).milliseconds
        if (!forPlayback) {
            val target = snapshot.items[startIndex]
            val artwork = loadResumptionArtwork(target.media.artworkUri)
            val fallbackUri = target.media.artworkUri.takeIf { artwork == null && isLocalArtworkUri(it) }
            val item = target.media.toNotificationItem(target.id.toString(), artwork, fallbackUri)
            return MediaResumptionResult(items = listOf(item), startIndex = 0, startPosition = startPosition)
        }
        // Push the active buffering/playing state immediately so Android Media3 can promote
        // the foreground service without waiting for an extra snapshotFlow frame.
        update(player.buildSystemMediaState())
        val items = snapshot.items.mapIndexed { index, entry ->
            val cachedArtwork = if (index == startIndex) {
                artworkRequest.artwork.takeIf { artworkRequest.source == entry.media.artworkUri }
            } else {
                null
            }
            entry.media.toNotificationItem(entry.id.toString(), cachedArtwork)
        }
        return MediaResumptionResult(items = items, startIndex = startIndex, startPosition = startPosition)
    }

    private suspend fun loadResumptionArtwork(uri: String?): MediaArtwork? {
        val source = uri?.takeIf { it.isNotBlank() } ?: return null
        if (artworkRequest.source == source && artworkRequest.artwork != null) {
            return artworkRequest.artwork
        }
        return try {
            withTimeoutOrNull(RESUMPTION_ARTWORK_TIMEOUT_MS.milliseconds) {
                loadArtwork(source)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    override fun update(state: SystemMediaState) {
        val old = previous
        if (old != null && isOnlyLinearPositionDrift(old, state)) {
            return
        }
        val source = state.media?.artworkUri
        val artwork = artworkRequest.artwork.takeIf { artworkRequest.source == source }
        val itemChanged = old?.entryId != state.entryId
        val sampleChanged = old == null || itemChanged || old.positionMs != state.positionMs
        val position =
            if (sampleChanged) state.positionMs.coerceAtLeast(0).milliseconds
            else playback.positionNow()
        if (
            !itemChanged &&
            sampleChanged &&
            abs((position - playback.positionNow()).inWholeMilliseconds) > 1000
        )
            discontinuity++
        val clockChanged =
            old == null ||
                    sampleChanged ||
                    old.playing != state.playing ||
                    old.loading != state.loading ||
                    old.idle != state.idle ||
                    old.speed != state.speed
        val phase =
            when {
                state.media == null || state.idle -> PlaybackPhase.Idle
                state.loading -> PlaybackPhase.Buffering
                else -> PlaybackPhase.Ready
            }
        playback =
            PlaybackState(
                playWhenReady = state.playing,
                phase = phase,
                position =
                    if (clockChanged) PositionSample(position, discontinuity = discontinuity)
                    else playback.position,
                duration = state.durationMs.takeIf { it > 0 }?.milliseconds,
                speed = state.speed.takeIf { it > 0 && it.isFinite() } ?: 1.0,
            )
        val actions =
            notification.supportedActions.toMutableSet().apply {
                if (state.media == null || !state.canFavourite) remove(MediaAction.SetLiked)
                if (!state.canGoNext) remove(MediaAction.Next)
                if (!state.canGoPrevious) remove(MediaAction.Previous)
                if (state.durationMs <= 0) {
                    remove(MediaAction.SeekTo)
                    remove(MediaAction.SeekBy)
                }
            }
        if (old?.queue != state.queue)
            queueItems = state.queue.map { it.media.toNotificationItem(it.id.toString()) }
        val currentItem =
            if (old?.media == state.media && old?.entryId == state.entryId) {
                notification.state.value.item
            } else {
                state.media?.toNotificationItem(state.entryId?.toString() ?: state.media.id, artwork)
            }
        notification.publish(
            MediaSessionState(
                item = currentItem,
                playback = playback,
                queue = queueItems,
                availableActions = actions,
                buttons = notificationButtons,
                liked = state.favourite.takeIf { state.media != null && state.canFavourite },
                volume = volumeToSliderPosition(state.volume).coerceAtMost(1f).toDouble(),
                shuffle = state.shuffle,
                repeatMode =
                    when (state.repeatMode) {
                        RepeatMode.Off -> NotificationRepeatMode.Off
                        RepeatMode.All -> NotificationRepeatMode.All
                        RepeatMode.One -> NotificationRepeatMode.One
                    },
            )
        )
        queueItems = notification.state.value.queue
        previous = state
        if (old?.media != null && state.media == null) notification.deactivate()
        if (!state.idle) artworkRequest.update(source, retry = itemChanged)
    }

    private fun isOnlyLinearPositionDrift(old: SystemMediaState, next: SystemMediaState): Boolean {
        if (
            old.media != next.media ||
            old.playing != next.playing ||
            old.loading != next.loading ||
            old.durationMs != next.durationMs ||
            old.canGoNext != next.canGoNext ||
            old.canGoPrevious != next.canGoPrevious ||
            old.speed != next.speed ||
            old.volume != next.volume ||
            old.shuffle != next.shuffle ||
            old.repeatMode != next.repeatMode ||
            old.entryId != next.entryId ||
            old.queue != next.queue ||
            old.favourite != next.favourite ||
            old.canFavourite != next.canFavourite ||
            old.idle != next.idle
        ) {
            return false
        }
        val extrapolatedMs = playback.positionNow().inWholeMilliseconds
        return abs(next.positionMs.coerceAtLeast(0L) - extrapolatedMs) < POSITION_DRIFT_REPUBLISH_MS
    }

    override fun close() {
        artworkRequest.close()
        notification.close()
    }
}

internal fun isLocalArtworkUri(uri: String?): Boolean =
    uri != null && (uri.startsWith("content://") || uri.startsWith("file://"))

internal fun PlayableMedia.toNotificationItem(
    entryId: String,
    artwork: MediaArtwork? = null,
    artworkUri: String? = null,
) =
    NowPlayingItem(
        mediaId = id,
        entryId = entryId,
        title = title,
        artists = listOfNotNull(artist.takeIf(String::isNotBlank)),
        album = album.takeIf(String::isNotBlank),
        artworkUri = artworkUri,
        artwork = artwork,
        kind =
            if (kind == MediaKind.Video) NotificationMediaKind.Video
            else NotificationMediaKind.Audio,
    )
