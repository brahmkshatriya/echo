package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.playback.AUTO_STALL_TRIGGER_MS
import dev.brahmkshatriya.echo.app.playback.AUTO_UPGRADE_STABLE_PLAYBACK_MS
import dev.brahmkshatriya.echo.app.playback.AdaptiveQualityCandidate
import dev.brahmkshatriya.echo.app.playback.AdaptiveStreamQualitySelector
import dev.brahmkshatriya.echo.app.playback.MediaQuality
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayableSource
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.estimateBitrateForCandidateBps
import dev.brahmkshatriya.echo.app.playback.extractStreamableBitDepth
import dev.brahmkshatriya.echo.app.playback.isLocalMediaUri
import dev.brahmkshatriya.echo.app.playback.isManifestMime
import dev.brahmkshatriya.echo.app.playback.normalizeBitrateToBps
import dev.brahmkshatriya.echo.app.playback.sanitizeMediaQualityId
import dev.brahmkshatriya.echo.app.playback.sanitizeMediaQualityLabel
import dev.brahmkshatriya.echo.app.playback.toPlayableSource
import dev.brahmkshatriya.echo.app.settings.StreamQualityPreference
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.Playability
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.knetworkquality.NetworkQualityMonitor
import dev.brahmkshatriya.knetworkquality.createNetworkQualityMonitor
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

internal data class ResolvedStreamDescriptor(
    val uri: String,
    val mimeType: String?,
    val audioMimeType: String?,
    val headers: Map<String, String>,
    val isVideo: Boolean,
    val playableSource: PlayableSource,
    val replayGain: ReplayGain? = null,
)

/**
 * Monitors network quality telemetry, drives adaptive mid-playback quality switches, orders
 * streamable candidates for user preferences, and translates extension [StreamMedia] descriptors
 * into player-ready [ResolvedStreamDescriptor]s.
 */
internal class ExtensionAdaptiveQualityCoordinator(
    private val session: PlayerSession,
    private val scope: CoroutineScope,
    private val sharedNetworkMonitorProvider: (() -> NetworkQualityMonitor?)? = null,
) {
    private var networkMonitor: NetworkQualityMonitor? = null
    private var ownsNetworkMonitor: Boolean = false
    private var networkObserverJob: Job? = null
    private var bufferingSinceMark: TimeSource.Monotonic.ValueTimeMark? = null
    private var stablePlayingSinceMark: TimeSource.Monotonic.ValueTimeMark? = null
    private var lastHealthyTickMark: TimeSource.Monotonic.ValueTimeMark? = null
    private var lastAdaptiveSwitchMark: TimeSource.Monotonic.ValueTimeMark? = null
    private var lastAdaptiveEvalMark: TimeSource.Monotonic.ValueTimeMark? = null
    private var stallWatchJob: Job? = null

    private fun ensureNetworkMonitor(): NetworkQualityMonitor {
        networkMonitor?.let { return it }
        val shared = sharedNetworkMonitorProvider?.invoke()
        if (shared != null) {
            networkMonitor = shared
            ownsNetworkMonitor = false
            return shared
        }
        return createNetworkQualityMonitor().also {
            networkMonitor = it
            ownsNetworkMonitor = true
        }
    }

    fun attach(preferredQuality: StreamQualityPreference) {
        val monitor = ensureNetworkMonitor()
        session.onAutoQualitySelected = ::handleAutoQualitySelected
        session.autoQualityModeEnabled = preferredQuality == StreamQualityPreference.Auto
        session.autoQualityStatusLabel = monitor.state.value.statusSummary()
        session.engine.onNetworkTelemetry = ::handleNetworkTelemetry
        scope.coroutineContext[Job]?.invokeOnCompletion { close() }
        launchNetworkQualityObserver(monitor)
    }

    fun close() {
        stallWatchJob?.cancel()
        stallWatchJob = null
        networkObserverJob?.cancel()
        networkObserverJob = null
        bufferingSinceMark = null
        stablePlayingSinceMark = null
        lastHealthyTickMark = null
        val monitor = networkMonitor
        val shouldCloseMonitor = ownsNetworkMonitor
        networkMonitor = null
        ownsNetworkMonitor = false
        if (shouldCloseMonitor) {
            try {
                monitor?.close()
            } catch (_: Throwable) {
            }
        }
    }

    fun onPreferredQualityChanged(
        value: StreamQualityPreference,
        isAttached: Boolean,
    ) {
        session.autoQualityModeEnabled = value == StreamQualityPreference.Auto
        networkMonitor?.state?.value?.let { session.autoQualityStatusLabel = it.statusSummary() }
        if (value == StreamQualityPreference.Auto && isAttached) {
            evaluateActiveAdaptiveQuality(
                isStallingNow = bufferingSinceMark != null,
                bypassCooldown = true,
                allowImmediateUpgrade = true,
            )
        }
    }

    fun orderStreamablesForPreference(
        streamables: List<Streamable>,
        preference: StreamQualityPreference,
    ): List<Streamable> {
        val sortedDesc = streamables.sortedWith(
            compareByDescending<Streamable>(::estimateStreamableBitrateBps)
                .thenByDescending { it.quality },
        )
        if (sortedDesc.size <= 1) return sortedDesc
        return when (preference) {
            StreamQualityPreference.Auto -> {
                val snapshot = networkMonitor?.state?.value ?: return sortedDesc
                val adaptiveCandidates = sortedDesc.mapIndexed { index, s ->
                    AdaptiveQualityCandidate(
                        id = index.toString(),
                        bitrateBps = estimateStreamableBitrateBps(s),
                    )
                }
                AdaptiveStreamQualitySelector
                    .orderCandidates(snapshot, adaptiveCandidates)
                    .mapNotNull { candidate -> candidate.id.toIntOrNull()?.let(sortedDesc::getOrNull) }
            }
            StreamQualityPreference.Highest -> sortedDesc
            StreamQualityPreference.Lowest -> sortedDesc.reversed()
            StreamQualityPreference.Balanced -> {
                val midIndex = sortedDesc.size / 2
                listOf(sortedDesc[midIndex]) + sortedDesc.filterIndexed { i, _ -> i != midIndex }
            }
        }
    }

    private fun estimateStreamableBitrateBps(streamable: Streamable): Int =
        estimateBitrateForCandidateBps(
            bitrate = streamable.bitrate,
            mimeType = streamable.mimeType,
            label = streamable.label,
            sampleRateHz = streamable.sampleRate,
            bitDepth = extractStreamableBitDepth(streamable),
        )

    fun buildUnresolvedMediaQualities(streamables: List<Streamable>): List<MediaQuality> {
        val usedIds = HashSet<String>(streamables.size * 2)
        return streamables.mapIndexed { index, streamable ->
            toUnresolvedMediaQuality(
                streamable = streamable,
                qualityId = sanitizeMediaQualityId(streamable.id, index, usedIds),
            )
        }
    }

    fun buildResolvedMediaQualities(
        candidates: List<Streamable>,
        chosenIndex: Int,
        resolved: ResolvedStreamDescriptor,
        existingQualities: List<MediaQuality>,
        forceRefresh: Boolean,
    ): List<MediaQuality> {
        val usedIds = HashSet<String>(candidates.size * 2)
        return candidates.mapIndexed { index, candidate ->
            val qualityId = sanitizeMediaQualityId(candidate.id, index, usedIds)
            if (index == chosenIndex) {
                toResolvedMediaQuality(candidate, resolved, qualityId)
            } else {
                val cached = if (!forceRefresh) {
                    existingQualities.firstOrNull {
                        it.isResolved && (it.id == qualityId || (candidate.id.isNotBlank() && it.streamableId == candidate.id))
                    }
                } else {
                    null
                }
                cached?.copy(id = qualityId) ?: toUnresolvedMediaQuality(candidate, qualityId)
            }
        }
    }

    private fun toUnresolvedMediaQuality(
        streamable: Streamable,
        qualityId: String,
    ): MediaQuality = MediaQuality(
        id = qualityId,
        label = sanitizeMediaQualityLabel(streamable),
        uri = "",
        mimeType = streamable.mimeType,
        bitrate = normalizeBitrateToBps(streamable.bitrate),
        sampleRate = streamable.sampleRate?.takeIf { it > 0 },
        bitDepth = extractStreamableBitDepth(streamable),
        streamableId = streamable.id,
        isResolved = false,
    )

    private fun toResolvedMediaQuality(
        streamable: Streamable,
        resolved: ResolvedStreamDescriptor,
        qualityId: String,
    ): MediaQuality = MediaQuality(
        id = qualityId,
        label = sanitizeMediaQualityLabel(streamable),
        uri = resolved.uri,
        mimeType = resolved.audioMimeType ?: resolved.mimeType,
        bitrate = normalizeBitrateToBps(streamable.bitrate),
        sampleRate = streamable.sampleRate?.takeIf { it > 0 },
        bitDepth = extractStreamableBitDepth(streamable),
        headers = resolved.headers,
        streamableId = streamable.id,
        isResolved = true,
        source = resolved.playableSource,
        replayGain = resolved.replayGain,
    )

    fun ensurePlayable(track: Track) {
        when (val playability = track.playability) {
            Playability.Playable -> Unit
            Playability.RegionLocked -> throw EchoError.RegionLocked.asException(
                "'${track.title}' is unavailable in your region",
            )
            Playability.Unreleased -> throw EchoError.Custom(
                code = "UNRELEASED",
                message = "'${track.title}' is not released yet",
            ).asException()
            is Playability.Unavailable -> throw EchoError.Custom(
                code = "UNAVAILABLE",
                message = playability.reason ?: "'${track.title}' is unavailable",
            ).asException()
        }
    }

    fun resolveStreamDescriptor(
        stream: StreamMedia,
        extId: String,
        trackId: String,
        streamableId: String,
        fallbackMimeType: String?,
    ): ResolvedStreamDescriptor {
        val source = stream.toPlayableSource(
            fallbackMimeType = fallbackMimeType,
            includeBackgroundVideo = true,
        ) ?: throw EchoError.NotSupported.asException(
            "Expected playable audio/video stream, got Subtitle",
        )
        return when (stream) {
            is StreamMedia.Http -> {
                val playbackMime = (source as? PlayableSource.Http)?.mimeType
                    ?: (source as? PlayableSource.LocalFile)?.mimeType
                    ?: stream.mimeType
                    ?: fallbackMimeType
                val audioMime = stream.mimeType?.takeUnless(::isManifestMime)
                    ?: fallbackMimeType?.takeUnless(::isManifestMime)
                ResolvedStreamDescriptor(
                    uri = stream.url,
                    mimeType = playbackMime,
                    audioMimeType = audioMime,
                    headers = stream.headers,
                    isVideo = stream.isVideo,
                    playableSource = source,
                    replayGain = stream.replayGain,
                )
            }
            is StreamMedia.LocalFile -> {
                val mime = stream.mimeType ?: fallbackMimeType
                ResolvedStreamDescriptor(
                    uri = stream.uri,
                    mimeType = mime,
                    audioMimeType = mime?.takeUnless(::isManifestMime),
                    headers = emptyMap(),
                    isVideo = stream.isVideo,
                    playableSource = source,
                    replayGain = stream.replayGain,
                )
            }
            is StreamMedia.Raw -> ResolvedStreamDescriptor(
                uri = "echo-raw://$extId/$trackId/$streamableId",
                mimeType = stream.mimeType,
                audioMimeType = stream.mimeType.takeUnless(::isManifestMime),
                headers = emptyMap(),
                isVideo = stream.isVideo || stream.mimeType.startsWith("video/", ignoreCase = true),
                playableSource = source,
                replayGain = stream.replayGain,
            )
            is StreamMedia.Merged -> resolveMergedDescriptor(
                stream = stream,
                extId = extId,
                trackId = trackId,
                streamableId = streamableId,
                fallbackMimeType = fallbackMimeType,
                mergedSource = source,
            )
            is StreamMedia.BackgroundVideo -> ResolvedStreamDescriptor(
                uri = stream.url,
                mimeType = fallbackMimeType,
                audioMimeType = fallbackMimeType?.takeUnless(::isManifestMime),
                headers = stream.headers,
                isVideo = true,
                playableSource = source,
            )
            is StreamMedia.Subtitle -> throw EchoError.NotSupported.asException(
                "Expected playable audio/video stream, got Subtitle",
            )
        }
    }

    private fun resolveMergedDescriptor(
        stream: StreamMedia.Merged,
        extId: String,
        trackId: String,
        streamableId: String,
        fallbackMimeType: String?,
        mergedSource: PlayableSource,
    ): ResolvedStreamDescriptor {
        val audioDesc = resolveStreamDescriptor(
            stream = stream.audio,
            extId = extId,
            trackId = trackId,
            streamableId = "$streamableId-audio",
            fallbackMimeType = fallbackMimeType,
        )
        val videoDesc = resolveStreamDescriptor(
            stream = stream.video,
            extId = extId,
            trackId = trackId,
            streamableId = "$streamableId-video",
            fallbackMimeType = null,
        )
        return ResolvedStreamDescriptor(
            uri = "echo-merged://$extId/$trackId/$streamableId",
            mimeType = videoDesc.mimeType ?: audioDesc.mimeType ?: fallbackMimeType,
            audioMimeType = audioDesc.audioMimeType ?: fallbackMimeType?.takeUnless(::isManifestMime),
            headers = emptyMap(),
            isVideo = true,
            playableSource = mergedSource,
            replayGain = audioDesc.replayGain,
        )
    }

    private fun launchNetworkQualityObserver(monitor: NetworkQualityMonitor) {
        networkObserverJob?.cancel()
        networkObserverJob = scope.launch {
            var lastTransportKey: Triple<*, *, *>? = null
            monitor.state.collect { snap ->
                session.autoQualityStatusLabel = snap.statusSummary()
                val transportKey = Triple(snap.transport, snap.isMetered, snap.isConnected)
                val transportChanged = lastTransportKey != null && lastTransportKey != transportKey
                lastTransportKey = transportKey
                if (transportChanged) {
                    evaluateActiveAdaptiveQuality(
                        isStallingNow = bufferingSinceMark != null,
                        bypassCooldown = false,
                        allowImmediateUpgrade = false,
                    )
                }
            }
        }
    }

    private fun handleNetworkTelemetry(
        estimatedBandwidthBps: Long?,
        isRemoteBuffering: Boolean,
        isRemotePlaying: Boolean,
        isSeeking: Boolean,
    ) {
        val monitor = networkMonitor ?: return
        val previousThroughput = monitor.state.value.measuredThroughputBps
        if (estimatedBandwidthBps != null && estimatedBandwidthBps > 0L) {
            monitor.recordBandwidthEstimate(estimatedBandwidthBps)
        }
        val bandwidthChanged = monitor.state.value.measuredThroughputBps != previousThroughput
        if (isRemoteBuffering && !isSeeking) {
            handleRemoteBufferingTelemetry(monitor)
            return
        }
        clearBufferingState()
        if (!isRemotePlaying || isSeeking) {
            stablePlayingSinceMark = null
            lastHealthyTickMark = null
            return
        }
        val now = TimeSource.Monotonic.markNow()
        if (stablePlayingSinceMark == null) {
            stablePlayingSinceMark = now
        }
        val healthyDeltaMs = lastHealthyTickMark?.elapsedNow()?.inWholeMilliseconds ?: 0L
        lastHealthyTickMark = now
        if (healthyDeltaMs > 0L) {
            monitor.recordHealthyProgress(healthyDeltaMs)
        }
        val evalElapsed = lastAdaptiveEvalMark?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE
        if (bandwidthChanged || evalElapsed >= 2_000L) {
            evaluateActiveAdaptiveQuality(
                isStallingNow = false,
                bypassCooldown = false,
                allowImmediateUpgrade = false,
            )
        }
    }

    private fun clearBufferingState() {
        bufferingSinceMark = null
        stallWatchJob?.cancel()
        stallWatchJob = null
    }

    private fun handleRemoteBufferingTelemetry(monitor: NetworkQualityMonitor) {
        stablePlayingSinceMark = null
        lastHealthyTickMark = null
        if (bufferingSinceMark != null) return
        bufferingSinceMark = TimeSource.Monotonic.markNow()
        stallWatchJob?.cancel()
        stallWatchJob = scope.launch {
            delay(AUTO_STALL_TRIGGER_MS.milliseconds)
            if (bufferingSinceMark != null) {
                monitor.recordStall()
                evaluateActiveAdaptiveQuality(
                    isStallingNow = true,
                    bypassCooldown = false,
                    allowImmediateUpgrade = false,
                )
            }
        }
    }

    private fun handleAutoQualitySelected(entryId: Int) {
        val monitor = networkMonitor ?: return
        val media = session.mediaFor(entryId) ?: return
        val candidates = buildAdaptiveCandidatesForMedia(media)
        if (candidates.size <= 1) return
        val targetId = AdaptiveStreamQualitySelector
            .orderCandidates(monitor.state.value, candidates)
            .firstOrNull()
            ?.id ?: return
        lastAdaptiveSwitchMark = TimeSource.Monotonic.markNow()
        stablePlayingSinceMark = null
        clearBufferingState()
        session.applyAdaptiveQuality(entryId, targetId)
    }

    private fun evaluateActiveAdaptiveQuality(
        isStallingNow: Boolean,
        bypassCooldown: Boolean,
        allowImmediateUpgrade: Boolean = false,
    ) {
        val monitor = networkMonitor ?: return
        val entryId = session.currentEntryId
        if (entryId < 0 || !session.isAutoQualityActiveFor(entryId)) return
        if (session.engine.isCrossfading) return
        val media = session.mediaFor(entryId) ?: return
        val currentQuality = session.qualityFor(entryId) ?: return
        if (!isRemoteMediaQuality(currentQuality)) return
        val candidates = buildAdaptiveCandidatesForMedia(media)
        if (candidates.size <= 1) return

        val now = TimeSource.Monotonic.markNow()
        lastAdaptiveEvalMark = now
        val elapsedSinceSwitch = if (bypassCooldown) {
            Long.MAX_VALUE
        } else {
            lastAdaptiveSwitchMark?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE
        }
        val stableMs = if (allowImmediateUpgrade && !isStallingNow) {
            AUTO_UPGRADE_STABLE_PLAYBACK_MS
        } else {
            stablePlayingSinceMark?.elapsedNow()?.inWholeMilliseconds ?: 0L
        }
        val targetId = AdaptiveStreamQualitySelector.evaluateMidPlaybackSwitch(
            snapshot = monitor.state.value,
            candidates = candidates,
            currentId = currentQuality.id,
            isStallingNow = isStallingNow,
            elapsedSinceLastSwitchMs = elapsedSinceSwitch,
            stablePlaybackMs = stableMs,
        ) ?: return
        lastAdaptiveSwitchMark = now
        stablePlayingSinceMark = null
        clearBufferingState()
        session.applyAdaptiveQuality(entryId, targetId)
    }

    private fun buildAdaptiveCandidatesForMedia(media: PlayableMedia): List<AdaptiveQualityCandidate> =
        media.availableQualities.map { q ->
            AdaptiveQualityCandidate(
                id = q.id,
                bitrateBps = estimateBitrateForCandidateBps(
                    bitrate = q.bitrate,
                    mimeType = q.mimeType,
                    label = q.label,
                    sampleRateHz = q.sampleRate,
                    bitDepth = q.bitDepth,
                    uri = q.uri,
                ),
            )
        }

    private fun isRemoteMediaQuality(quality: MediaQuality): Boolean =
        quality.source !is PlayableSource.LocalFile &&
            quality.source !is PlayableSource.Raw &&
            (quality.uri.isBlank() || !isLocalMediaUri(quality.uri))
}
