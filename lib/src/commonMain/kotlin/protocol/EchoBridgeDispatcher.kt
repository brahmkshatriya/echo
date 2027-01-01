package dev.brahmkshatriya.echo.protocol

import dev.brahmkshatriya.echo.dsl.EchoBundle
import dev.brahmkshatriya.echo.dsl.EchoHostServices
import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
import dev.brahmkshatriya.echo.models.ByteChunkReader
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoException
import dev.brahmkshatriya.echo.models.ExtensionEventReader
import dev.brahmkshatriya.echo.models.SeekableByteStream
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.models.defaultMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

public fun interface RawStreamRegistrar {
    public fun register(stream: SeekableByteStream): Long
}

private interface ActiveBridgeStream {
    suspend fun read(maxBytes: Int): ByteArray
    suspend fun write(chunk: ByteArray): Int =
        throw EchoError.NotSupported.asException("Stream does not accept writes")
    suspend fun close(reason: Int)
}

private const val MAX_REGISTERED_RAW_STREAMS: Int = 256
private const val MAX_WIRE_STACK_TRACE_CHARS: Int = 8_192

private fun Throwable.boundedWireStackTrace(): String =
    stackTraceToString().let { raw ->
        if (raw.length <= MAX_WIRE_STACK_TRACE_CHARS) raw else raw.take(MAX_WIRE_STACK_TRACE_CHARS) + "\n... (truncated)"
    }

public class EchoBridgeDispatcher(
    private val bundle: EchoBundle,
    private val servicesFactory: (WireHandshakeRequest) -> EchoHostServices,
    rawStreamRegistrar: RawStreamRegistrar? = null,
) : EchoWasmBridge {
    private var instance: EchoRuntimeInstance? = null
    private var workerIndex: Int = 0
    private var nextHandleId: Long = 1L
    private val registeredRawStreams = linkedMapOf<Long, SeekableByteStream>()
    private val evictedRawStreams = mutableListOf<SeekableByteStream>()
    private val openStreams = linkedMapOf<Long, ActiveBridgeStream>()
    private val effectiveRawStreamRegistrar: RawStreamRegistrar = rawStreamRegistrar ?: RawStreamRegistrar { stream ->
        val seq = nextHandleId++ and 0x0000_FFFF_FFFF_FFFFL
        val handle = ((workerIndex.toLong() and 0xFFFFL) shl 48) or seq
        while (registeredRawStreams.size >= MAX_REGISTERED_RAW_STREAMS) {
            val eldestKey = registeredRawStreams.keys.firstOrNull() ?: break
            registeredRawStreams.remove(eldestKey)?.let { evictedRawStreams += it }
        }
        registeredRawStreams[handle] = stream
        handle
    }

    public fun currentInstanceOrNull(): EchoRuntimeInstance? = instance

    public suspend fun releaseRawStream(handle: Long) {
        val removed = registeredRawStreams.remove(handle) ?: return
        closeStreamBestEffort(removed)
    }

    private suspend fun drainEvictedRawStreams() {
        if (evictedRawStreams.isEmpty()) return
        val toClose = evictedRawStreams.toList()
        evictedRawStreams.clear()
        for (stream in toClose) {
            closeStreamBestEffort(stream)
        }
    }

    private suspend fun closeStreamBestEffort(stream: SeekableByteStream) {
        try {
            stream.close()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
    }

    override suspend fun handshake(request: ByteArray): ByteArray {
        val req = decodeWire<WireHandshakeRequest>(request)
        val registeredIds = bundle.registeredIds()
        if (req.protocolVersion != ECHO_BRIDGE_PROTOCOL_VERSION) {
            return encodeWire(
                WireHandshakeResponse(
                    protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                    registeredIds = registeredIds,
                    error = EchoError.NotSupported,
                ),
            )
        }
        val definition = bundle.create(req.info.id)
            ?: return encodeWire(
                WireHandshakeResponse(
                    protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                    registeredIds = registeredIds,
                    error = EchoError.Custom("extension-not-found", "Unknown extension id '${req.info.id}'"),
                ),
            )
        val created = try {
            definition.instantiate(servicesFactory(req))
        } catch (c: CancellationException) {
            throw c
        } catch (exception: EchoException) {
            return encodeWire(
                WireHandshakeResponse(
                    protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                    registeredIds = registeredIds,
                    error = exception.error,
                    errorMessage = exception.message,
                    errorType = exception.guestExceptionType ?: exception::class.simpleName,
                    errorStackTrace = exception.guestStackTrace ?: exception.boundedWireStackTrace(),
                ),
            )
        } catch (throwable: Throwable) {
            val message = throwable.message ?: throwable::class.simpleName ?: "Extension initialization failed"
            return encodeWire(
                WireHandshakeResponse(
                    protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                    registeredIds = registeredIds,
                    error = EchoError.Custom("handshake-failed", message),
                    errorMessage = message,
                    errorType = throwable::class.simpleName,
                    errorStackTrace = throwable.boundedWireStackTrace(),
                ),
            )
        }
        instance = created
        workerIndex = req.workerIndex.coerceAtLeast(0)
        return encodeWire(
            WireHandshakeResponse(
                protocolVersion = ECHO_BRIDGE_PROTOCOL_VERSION,
                registeredIds = registeredIds,
                activeExtensionId = created.info.id,
                capabilities = created.capabilities,
                settingsSchema = created.settingsSchema,
                authMethods = created.authMethods,
                customActions = created.customActions,
                trackerScope = created.trackerScope,
                trackerProgressIntervalMs = created.trackerProgressIntervalMs,
                backgroundScope = created.backgroundScope,
                playerEngine = created.playerEngineDescriptor,
                cliCommands = created.cliCommands,
                hasSettingChangeListeners = created.hasSettingChangeListeners,
                maxWorkers = created.maxWorkers,
            ),
        )
    }

    override suspend fun invoke(request: ByteArray): ByteArray {
        val active = instance ?: return encodeFailure(
            EchoError.Custom("not-initialized", "Echo bridge handshake has not been completed"),
            "Echo bridge handshake has not been completed",
        )
        return try {
            val result = dispatch(active, decodeWire<EchoWireRequest>(request))
            drainEvictedRawStreams()
            encodeWire(WireEnvelope(ok = true, data = result))
        } catch (c: CancellationException) {
            throw c
        } catch (exception: EchoException) {
            encodeFailure(
                error = exception.error,
                message = exception.message,
                errorType = exception.guestExceptionType ?: exception::class.simpleName,
                errorStackTrace = exception.guestStackTrace ?: exception.boundedWireStackTrace(),
            )
        } catch (throwable: Throwable) {
            val message = throwable.message ?: throwable::class.simpleName ?: "Extension execution failed"
            encodeFailure(
                error = EchoError.Custom("guest-exception", message),
                message = message,
                errorType = throwable::class.simpleName,
                errorStackTrace = throwable.boundedWireStackTrace(),
            )
        }
    }

    override suspend fun streamOpen(request: ByteArray): ByteArray {
        val active = instance ?: return encodeFailure(
            EchoError.Custom("not-initialized", "Echo bridge handshake has not been completed"),
            "Echo bridge handshake has not been completed",
        )
        return try {
            val response = openStreamInternal(active, decodeWire<EchoStreamRequest>(request))
            encodeWire(WireEnvelope(ok = true, data = encodeWire(response)))
        } catch (c: CancellationException) {
            throw c
        } catch (exception: EchoException) {
            encodeFailure(
                error = exception.error,
                message = exception.message,
                errorType = exception.guestExceptionType ?: exception::class.simpleName,
                errorStackTrace = exception.guestStackTrace ?: exception.boundedWireStackTrace(),
            )
        } catch (throwable: Throwable) {
            val message = throwable.message ?: throwable::class.simpleName ?: "Stream open failed"
            encodeFailure(
                error = EchoError.Custom("stream-open-failed", message),
                message = message,
                errorType = throwable::class.simpleName,
                errorStackTrace = throwable.boundedWireStackTrace(),
            )
        }
    }

    override suspend fun streamRead(streamId: Long, maxBytes: Int): ByteArray {
        require(maxBytes > 0) { "maxBytes must be positive: $maxBytes" }
        val stream = openStreams[streamId]
            ?: throw EchoError.Custom("stream-not-found", "Unknown stream handle $streamId").asException()
        val chunk = stream.read(maxBytes)
        if (chunk.isEmpty()) {
            openStreams.remove(streamId)?.close(EchoStreamCloseReason.NORMAL)
        }
        return chunk
    }

    override suspend fun streamWrite(streamId: Long, chunk: ByteArray): Int {
        val stream = openStreams[streamId]
            ?: throw EchoError.Custom("stream-not-found", "Unknown stream handle $streamId").asException()
        return stream.write(chunk)
    }

    override suspend fun streamClose(streamId: Long, reason: Int) {
        val stream = openStreams.remove(streamId) ?: return
        stream.close(reason)
    }

    private suspend fun openStreamInternal(
        active: EchoRuntimeInstance,
        req: EchoStreamRequest,
    ): WireStreamOpenResponse = when (req) {
        is EchoStreamRequest.RawMedia -> {
            val rawStream = registeredRawStreams.remove(req.rawHandle)?.also {
                registeredRawStreams[req.rawHandle] = it
            } ?: throw EchoError.Custom("raw-stream-not-found", "Unknown raw stream handle ${req.rawHandle}").asException()
            val reader: ByteChunkReader = rawStream.open(req.offset, req.length)
            val streamId = nextHandleId++
            openStreams[streamId] = object : ActiveBridgeStream {
                override suspend fun read(maxBytes: Int): ByteArray = reader.read(maxBytes) ?: ByteArray(0)
                override suspend fun close(reason: Int) {
                    reader.close()
                }
            }
            WireStreamOpenResponse(
                streamId = streamId,
                contentLength = rawStream.contentLength,
                seekable = rawStream.seekable,
            )
        }

        EchoStreamRequest.Events -> {
            val reader: ExtensionEventReader = active.openBackgroundEvents()
            val streamId = nextHandleId++
            openStreams[streamId] = object : ActiveBridgeStream {
                override suspend fun read(maxBytes: Int): ByteArray {
                    val event = reader.next() ?: return ByteArray(0)
                    return encodeWire(event)
                }

                override suspend fun close(reason: Int) {
                    reader.close()
                }
            }
            WireStreamOpenResponse(streamId = streamId)
        }
    }

    public suspend fun shutdown() {
        val streams = openStreams.values.toList()
        openStreams.clear()
        val rawStreams = registeredRawStreams.values.toList() + evictedRawStreams.toList()
        registeredRawStreams.clear()
        evictedRawStreams.clear()
        val active = instance
        instance = null
        withContext(NonCancellable) {
            var cancellation: CancellationException? = null
            for (stream in streams) {
                try {
                    stream.close(EchoStreamCloseReason.CANCELLED)
                } catch (c: CancellationException) {
                    if (cancellation == null) cancellation = c
                } catch (_: Throwable) {
                }
            }
            for (rawStream in rawStreams) {
                try {
                    rawStream.close()
                } catch (c: CancellationException) {
                    if (cancellation == null) cancellation = c
                } catch (_: Throwable) {
                }
            }
            if (active != null) {
                try {
                    active.stop()
                } catch (c: CancellationException) {
                    if (cancellation == null) cancellation = c
                }
            }
            cancellation?.let { throw it }
        }
    }

    private suspend fun dispatch(active: EchoRuntimeInstance, req: EchoWireRequest): ByteArray = when (req) {
        // Lifecycle
        EchoWireRequest.OnStart -> {
            active.start()
            ByteArray(0)
        }
        EchoWireRequest.OnStop -> {
            active.stop()
            ByteArray(0)
        }
        EchoWireRequest.OnSelected -> {
            active.selected()
            ByteArray(0)
        }
        is EchoWireRequest.SettingChanged -> {
            active.applySettingSnapshotUpdate(req.key, req.encodedValue)
            ByteArray(0)
        }
        is EchoWireRequest.InvokeSettingAction -> {
            active.invokeSettingAction(req.key)
            ByteArray(0)
        }
        is EchoWireRequest.NetworkStateChanged -> {
            active.updateNetworkState(req.state)
            ByteArray(0)
        }

        // Feeds & Search
        EchoWireRequest.HomeTabs -> encodeWire(active.homeTabs())
        is EchoWireRequest.HomePage -> encodeWire(active.homePage(req.tab, req.cursor).toWire())
        EchoWireRequest.LibraryTabs -> encodeWire(active.libraryTabs())
        is EchoWireRequest.LibraryPage -> encodeWire(active.libraryPage(req.tab, req.cursor).toWire())
        is EchoWireRequest.QuickSearch -> encodeWire(active.quickSearch(req.query))
        is EchoWireRequest.DeleteQuickSearch -> {
            active.deleteQuickSearch(req.item)
            ByteArray(0)
        }
        is EchoWireRequest.SearchTabs -> encodeWire(active.searchTabs(req.query))
        is EchoWireRequest.SearchResults -> encodeWire(active.searchResults(req.query, req.tab, req.cursor).toWire())
        is EchoWireRequest.LoadFeed -> encodeWire(active.loadFeed(req.ref, req.tab, req.cursor).toWire())
        is EchoWireRequest.LoadFeedTabs -> encodeWire(active.loadFeedTabs(req.ref))

        // Tracks
        is EchoWireRequest.TrackLoad -> encodeWire(active.loadTrack(req.track))
        is EchoWireRequest.TrackStream -> encodeWire(active.resolveStream(req.track, req.streamable).toWire(effectiveRawStreamRegistrar))
        is EchoWireRequest.TrackChapters -> encodeWire(active.loadTrackChapters(req.track))
        is EchoWireRequest.TrackFeed -> encodeWire(active.loadTrackFeed(req.track, req.tab, req.cursor).toWire())
        is EchoWireRequest.TrackFeedTabs -> encodeWire(active.loadTrackFeedTabs(req.track))

        // Albums
        is EchoWireRequest.AlbumLoad -> encodeWire(active.loadAlbum(req.album))
        is EchoWireRequest.AlbumTracks -> encodeWire(active.loadAlbumTracks(req.album, req.cursor).toWire())
        is EchoWireRequest.AlbumFeed -> encodeWire(active.loadAlbumFeed(req.album, req.tab, req.cursor).toWire())
        is EchoWireRequest.AlbumFeedTabs -> encodeWire(active.loadAlbumFeedTabs(req.album))

        // Artists
        is EchoWireRequest.ArtistLoad -> encodeWire(active.loadArtist(req.artist))
        is EchoWireRequest.ArtistFeed -> encodeWire(active.loadArtistFeed(req.artist, req.tab, req.cursor).toWire())
        is EchoWireRequest.ArtistFeedTabs -> encodeWire(active.loadArtistFeedTabs(req.artist))

        // Playlists
        is EchoWireRequest.PlaylistLoad -> encodeWire(active.loadPlaylist(req.playlist))
        is EchoWireRequest.PlaylistTracks -> encodeWire(active.loadPlaylistTracks(req.playlist, req.cursor).toWire())
        is EchoWireRequest.PlaylistFeed -> encodeWire(active.loadPlaylistFeed(req.playlist, req.tab, req.cursor).toWire())
        is EchoWireRequest.PlaylistFeedTabs -> encodeWire(active.loadPlaylistFeedTabs(req.playlist))
        is EchoWireRequest.PlaylistEditable -> {
            val entries = active.editablePlaylists(req.track).map { [playlist, contains] ->
                WireEditablePlaylistEntry(playlist, contains)
            }
            encodeWire(entries)
        }
        is EchoWireRequest.PlaylistCreate -> encodeWire(active.createPlaylist(req.title, req.description))
        is EchoWireRequest.PlaylistDelete -> {
            active.deletePlaylist(req.playlist)
            ByteArray(0)
        }
        is EchoWireRequest.PlaylistEditMetadata -> {
            active.editPlaylistMetadata(req.playlist, req.title, req.description)
            ByteArray(0)
        }
        is EchoWireRequest.PlaylistAddTracks -> {
            active.addPlaylistTracks(req.playlist, req.existing, req.index, req.newTracks)
            ByteArray(0)
        }
        is EchoWireRequest.PlaylistRemoveTracks -> {
            active.removePlaylistTracks(req.playlist, req.existing, req.indices)
            ByteArray(0)
        }
        is EchoWireRequest.PlaylistMoveTrack -> {
            active.movePlaylistTrack(req.playlist, req.existing, req.fromIndex, req.toIndex)
            ByteArray(0)
        }
        is EchoWireRequest.PlaylistEditCover -> {
            active.editPlaylistCover(req.playlist, req.bytes, req.mimeType)
            ByteArray(0)
        }
        is EchoWireRequest.PlaylistEditPrivacy -> {
            active.editPlaylistPrivacy(req.playlist, req.isPrivate)
            ByteArray(0)
        }
        is EchoWireRequest.PlaylistChanged -> {
            active.notifyPlaylistChanged(req.playlist)
            ByteArray(0)
        }

        // Radio
        is EchoWireRequest.RadioFrom -> encodeWire(active.radioFrom(req.item, req.context))
        is EchoWireRequest.RadioTracks -> encodeWire(active.loadRadioTracks(req.radio, req.cursor).toWire())

        // Actions
        is EchoWireRequest.ActionIsLiked -> encodeWire(active.isLiked(req.item))
        is EchoWireRequest.ActionSetLiked -> {
            active.setLiked(req.item, req.liked)
            ByteArray(0)
        }
        is EchoWireRequest.ActionIsSaved -> encodeWire(active.isSaved(req.item))
        is EchoWireRequest.ActionSetSaved -> {
            active.setSaved(req.item, req.saved)
            ByteArray(0)
        }
        is EchoWireRequest.ActionIsFollowing -> encodeWire(active.isFollowing(req.item))
        is EchoWireRequest.ActionFollowCount -> encodeWire(active.followCount(req.item))
        is EchoWireRequest.ActionSetFollowing -> {
            active.setFollowing(req.item, req.following)
            ByteArray(0)
        }
        is EchoWireRequest.ActionIsHidden -> encodeWire(active.isHidden(req.item))
        is EchoWireRequest.ActionSetHidden -> {
            active.setHidden(req.item, req.hidden)
            ByteArray(0)
        }
        is EchoWireRequest.ActionShare -> encodeWire(active.shareUrl(req.item))
        is EchoWireRequest.ActionCustom -> {
            active.invokeCustomAction(req.id, req.context)
            ByteArray(0)
        }

        // Auth
        is EchoWireRequest.AuthAccountChanged -> {
            active.notifyAccountChanged(req.account, req.secrets)
            ByteArray(0)
        }
        is EchoWireRequest.AuthWebComplete -> encodeWire(active.completeWebLogin(req.id, req.result))
        is EchoWireRequest.AuthFormSubmit -> encodeWire(active.submitFormLogin(req.id, req.values))

        // Lyrics
        is EchoWireRequest.LyricsForTrack -> encodeWire(active.lyricsForTrack(req.track, req.cursor).toWire())
        is EchoWireRequest.LyricsSearch -> encodeWire(active.searchLyrics(req.query, req.cursor).toWire())
        is EchoWireRequest.LyricsLoad -> encodeWire(active.loadLyrics(req.lyrics))

        // Backgrounds
        is EchoWireRequest.BackgroundsForTrack -> encodeWire(active.backgroundsForTrack(req.track, req.extensionId))
        is EchoWireRequest.BackgroundLoad -> encodeWire(active.loadBackground(req.background))

        // Tracker
        is EchoWireRequest.TrackerTrackChanged -> {
            active.trackChanged(req.details)
            ByteArray(0)
        }
        is EchoWireRequest.TrackerPlayingChanged -> {
            active.playingChanged(req.details, req.isPlaying)
            ByteArray(0)
        }
        is EchoWireRequest.TrackerSeeked -> {
            active.seeked(req.details)
            ByteArray(0)
        }
        is EchoWireRequest.TrackerProgress -> {
            active.trackerProgress(req.details)
            ByteArray(0)
        }
        is EchoWireRequest.TrackerMarkThreshold -> encodeWire(active.trackerMarkThresholdMs(req.details))
        is EchoWireRequest.TrackerMark -> {
            active.trackerMark(req.details)
            ByteArray(0)
        }

        // Streams
        is EchoWireRequest.RawStreamRelease -> {
            releaseRawStream(req.handle)
            ByteArray(0)
        }

        // Links & Custom Images
        is EchoWireRequest.ResolveLink -> encodeWire(active.resolveLink(req.url))
        is EchoWireRequest.LoadImage -> encodeWire(active.loadImage(req.id))

        // Declarative UI
        is EchoWireRequest.LoadUiSurface -> encodeWire(active.loadUiSurface(req.surfaceId, req.payload))
        is EchoWireRequest.InvokeUiAction -> encodeWire(
            active.invokeUiAction(req.surfaceId, req.actionId, req.payload, req.values),
        )

        // Player Engine
        is EchoWireRequest.PlayerCreateDeck -> encodeWire(active.playerCreateDeck(req.config))
        is EchoWireRequest.PlayerLoad -> {
            active.playerLoad(req.deckId, req.source, req.playWhenReady, req.uriOverride)
            ByteArray(0)
        }
        is EchoWireRequest.PlayerPlay -> {
            active.playerPlay(req.deckId)
            ByteArray(0)
        }
        is EchoWireRequest.PlayerPause -> {
            active.playerPause(req.deckId)
            ByteArray(0)
        }
        is EchoWireRequest.PlayerStop -> {
            active.playerStop(req.deckId)
            ByteArray(0)
        }
        is EchoWireRequest.PlayerSeekTo -> {
            active.playerSeekTo(req.deckId, req.positionMs)
            ByteArray(0)
        }
        is EchoWireRequest.PlayerSetVolume -> {
            active.playerSetVolume(req.deckId, req.volume)
            ByteArray(0)
        }
        is EchoWireRequest.PlayerSetMuted -> {
            active.playerSetMuted(req.deckId, req.muted)
            ByteArray(0)
        }
        is EchoWireRequest.PlayerSetSpeed -> {
            active.playerSetSpeed(req.deckId, req.speed)
            ByteArray(0)
        }
        is EchoWireRequest.PlayerSetAudioOutput -> {
            active.playerSetAudioOutput(req.deckId, req.deviceId)
            ByteArray(0)
        }
        is EchoWireRequest.PlayerPollState -> encodeWire(active.playerPollState(req.deckId))
        is EchoWireRequest.PlayerCloseDeck -> {
            active.playerCloseDeck(req.deckId)
            ByteArray(0)
        }

        // Extension CLI
        is EchoWireRequest.CliInvoke -> encodeWire(active.invokeCliCommand(req.input))
    }

    private fun encodeFailure(
        error: EchoError,
        message: String?,
        errorType: String? = null,
        errorStackTrace: String? = null,
    ): ByteArray = encodeWire(
        WireEnvelope(
            ok = false,
            error = error,
            errorMessage = message,
            errorType = errorType,
            errorStackTrace = errorStackTrace,
        ),
    )
}

public fun StreamMedia.toWire(registrar: RawStreamRegistrar): WireStreamMedia = when (this) {
    is StreamMedia.Http -> WireStreamMedia.Http(this)
    is StreamMedia.LocalFile -> WireStreamMedia.LocalFile(this)
    is StreamMedia.Raw -> WireStreamMedia.Raw(
        handle = registrar.register(stream),
        contentLength = stream.contentLength,
        seekable = stream.seekable,
        mimeType = mimeType,
        isVideo = isVideo,
        isLive = isLive,
        replayGain = replayGain,
    )
    is StreamMedia.Merged -> WireStreamMedia.Merged(
        audio = audio.toWire(registrar),
        video = video.toWire(registrar),
    )
    is StreamMedia.Subtitle -> WireStreamMedia.Subtitle(this)
    is StreamMedia.BackgroundVideo -> WireStreamMedia.BackgroundVideo(this)
}

public fun WireEnvelope.unwrapData(): ByteArray {
    if (ok) return data
    val err = error ?: EchoError.Custom("wire-error", errorMessage)
    throw EchoException(
        error = err,
        message = errorMessage ?: err.defaultMessage(),
        guestExceptionType = errorType,
        guestStackTrace = errorStackTrace,
    )
}

public inline fun <reified T> ByteArray.decodeEnvelope(): T =
    decodeWire(decodeWire<WireEnvelope>(this).unwrapData())

public fun ByteArray.decodeUnitEnvelope() {
    decodeWire<WireEnvelope>(this).unwrapData()
}
