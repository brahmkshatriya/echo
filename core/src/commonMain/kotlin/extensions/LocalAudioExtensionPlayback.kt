package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.app.playback.LocalAudioFile
import dev.brahmkshatriya.echo.app.playback.MediaQuality
import dev.brahmkshatriya.echo.app.playback.PlayableMedia
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.QueueSeed
import dev.brahmkshatriya.echo.app.playback.deriveTitleFromFileName
import dev.brahmkshatriya.echo.app.playback.extractDisplayUri
import dev.brahmkshatriya.echo.app.playback.extractStreamableBitDepth
import dev.brahmkshatriya.echo.app.playback.guessAudioMimeType
import dev.brahmkshatriya.echo.app.playback.isPlayableStreamable
import dev.brahmkshatriya.echo.app.playback.normalizeBitrateToBps
import dev.brahmkshatriya.echo.app.playback.sanitizeMediaQualityLabel
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

const val OFFLINE_EXTENSION_ID: String = "echo-offline"

private const val OFFLINE_EXTRA_PLAY_URI: String = "offline_play_uri"
private const val OFFLINE_EXTRA_REPLAY_GAIN_JSON: String = "offline_replay_gain_json"

private val LocalPlaybackExtrasJson: Json = Json {
    ignoreUnknownKeys = true
}

/**
 * Resolves [LocalAudioFile] entries through the enabled `echo-offline` extension when available
 * so embedded tags, artwork, ReplayGain, chapters, and the Offline extension identity carry over
 * to playback. Falls back per file to bare local-file [PlayableMedia] if Offline is disabled or
 * cannot parse the file.
 */
suspend fun resolveLocalAudioFilesWithOfflineExtension(
    files: List<LocalAudioFile>,
    extensions: ExtensionComponent,
    queueId: String = "local-files",
): List<PlayableMedia> = withContext(extensions.dispatcher) {
    if (files.isEmpty()) return@withContext emptyList()
    val offlineExt = findEnabledOfflineDeepLinkExtension(extensions)
    val handle = offlineExt?.handle
    files.mapNotNull { file ->
        val uri = file.uri.trim().takeIf(String::isNotEmpty) ?: return@mapNotNull null
        val resolvedTrack = if (handle != null && uri.startsWith("file://", ignoreCase = true)) {
            val target = runCatchingNonCancellation { handle.resolveLink(uri) }.getOrNull()
            (target as? DeepLinkTarget.Media)?.item as? Track
        } else {
            null
        }
        if (resolvedTrack != null && offlineExt != null) {
            buildResolvedLocalPlayableMedia(
                extensionId = offlineExt.id,
                extensions = extensions,
                file = file,
                track = resolvedTrack,
            )
        } else {
            buildFallbackLocalPlayableMedia(queueId = queueId, file = file, uri = uri)
        }
    }
}

/**
 * Resolves [files] off the UI thread through `echo-offline` when enabled, then replaces the
 * player queue on [ExtensionComponent.uiDispatcher] and starts playback.
 */
suspend fun PlayerSession.playLocalAudioFilesWithOfflineExtension(
    files: List<LocalAudioFile>,
    extensions: ExtensionComponent,
    queueId: String = "local-files",
    multiTitle: String = "Local Files",
): Boolean {
    val playable = resolveLocalAudioFilesWithOfflineExtension(
        files = files,
        extensions = extensions,
        queueId = queueId,
    )
    if (playable.isEmpty()) return false
    val queueTitle = if (playable.size == 1) playable.first().title else multiTitle
    withContext(extensions.uiDispatcher) {
        replaceQueue(
            seeds = listOf(QueueSeed(id = queueId, title = queueTitle, items = playable)),
            startPlaying = true,
        )
    }
    return true
}

private suspend fun findEnabledOfflineDeepLinkExtension(
    extensions: ExtensionComponent,
): ManagedExtension? {
    var candidate = extensions.getExtensionSnapshot(OFFLINE_EXTENSION_ID)
        ?: extensions.get(OFFLINE_EXTENSION_ID)
    if (candidate == null && extensions.extensions.isEmpty()) {
        runCatchingNonCancellation { extensions.initialize() }
        candidate = extensions.getExtensionSnapshot(OFFLINE_EXTENSION_ID)
            ?: extensions.get(OFFLINE_EXTENSION_ID)
    }
    return candidate?.takeIf {
        it.enabled && it.isLoaded && Capability.DeepLink in it.capabilities && it.handle != null
    }
}

private fun buildResolvedLocalPlayableMedia(
    extensionId: String,
    extensions: ExtensionComponent,
    file: LocalAudioFile,
    track: Track,
): PlayableMedia {
    val resolvedCover = (track.cover as? ImageSource.Custom)?.let { custom ->
        extensions.peekCachedCustomImage(extensionId, custom.id)?.source ?: track.cover
    } ?: track.cover
    val effectiveTrack = if (resolvedCover !== track.cover) track.copy(cover = resolvedCover) else track
    val artworkUri = resolvedCover.extractDisplayUri() ?: file.artworkUri
    val primaryStreamable = effectiveTrack.streamables.firstOrNull(::isPlayableStreamable)
    val resolvedUri = effectiveTrack.extras[OFFLINE_EXTRA_PLAY_URI]?.takeIf(String::isNotBlank) ?: file.uri.trim()
    val effectiveMimeType = primaryStreamable?.mimeType ?: file.mimeType ?: guessAudioMimeType(file.fileName)
    val qualityId = primaryStreamable?.id?.trim()?.takeIf { it.isNotEmpty() && it != "original" } ?: "local"
    val qualityLabel = primaryStreamable?.let(::sanitizeMediaQualityLabel) ?: "Local Audio"
    val quality = MediaQuality(
        id = qualityId,
        label = qualityLabel,
        uri = resolvedUri,
        mimeType = effectiveMimeType,
        bitrate = normalizeBitrateToBps(primaryStreamable?.bitrate),
        sampleRate = primaryStreamable?.sampleRate?.takeIf { it > 0 },
        bitDepth = primaryStreamable?.let(::extractStreamableBitDepth),
        streamableId = primaryStreamable?.id,
        isResolved = true,
        replayGain = decodeOfflineReplayGain(effectiveTrack.extras[OFFLINE_EXTRA_REPLAY_GAIN_JSON]),
    )
    return PlayableMedia(
        id = "$extensionId:${effectiveTrack.id}",
        uri = resolvedUri,
        title = effectiveTrack.title.ifBlank {
            file.title?.takeIf(String::isNotBlank) ?: deriveTitleFromFileName(file.fileName)
        },
        artist = effectiveTrack.artists.joinToString(", ") { it.name }.ifBlank { file.artist },
        album = effectiveTrack.album?.title ?: file.album,
        artworkUri = artworkUri,
        durationMs = effectiveTrack.durationMs ?: file.durationMs,
        mimeType = effectiveMimeType,
        qualities = listOf(quality),
        extensionId = extensionId,
        sourceTrack = effectiveTrack,
        isStreamResolved = true,
    )
}

private fun buildFallbackLocalPlayableMedia(
    queueId: String,
    file: LocalAudioFile,
    uri: String,
): PlayableMedia = PlayableMedia(
    id = "$queueId:$uri",
    uri = uri,
    title = file.title?.takeIf(String::isNotBlank) ?: deriveTitleFromFileName(file.fileName),
    artist = file.artist,
    album = file.album,
    artworkUri = file.artworkUri,
    durationMs = file.durationMs,
    mimeType = file.mimeType ?: guessAudioMimeType(file.fileName),
    isStreamResolved = true,
)

private fun decodeOfflineReplayGain(rawJson: String?): ReplayGain? {
    if (rawJson.isNullOrBlank()) return null
    return runCatching {
        LocalPlaybackExtrasJson.decodeFromString(ReplayGain.serializer(), rawJson)
    }.getOrNull()
}
