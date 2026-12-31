package dev.brahmkshatriya.echo.app.playback

import dev.brahmkshatriya.echo.app.extensions.RadioTrackFilter
import dev.brahmkshatriya.echo.app.extensions.formatRadioQueueTitle
import dev.brahmkshatriya.echo.app.extensions.resolveAutoRadioSeed
import dev.brahmkshatriya.echo.app.ui.errors.composeErrorSummary
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.kaudiooutput.AudioOutputs
import dev.brahmkshatriya.kaudiooutput.desktop
import dev.brahmkshatriya.kmedianotification.MediaSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

private class NoopSystemMediaSession : SystemMediaSession {
    override val notification: MediaSession
        get() = error("Unused in unit test")

    override fun activate() {}

    override fun update(state: SystemMediaState) {}

    override fun close() {}
}

private class RecordingSystemMediaSession : SystemMediaSession {
    override val notification: MediaSession
        get() = error("Unused in unit test")

    val updates = mutableListOf<SystemMediaState>()

    override fun activate() {}

    override fun update(state: SystemMediaState) {
        updates += state
    }

    override fun close() {}
}

private class FakePlayerDeck(
    private val onLoad: suspend (FakePlayerDeck, PlayableSource, String?) -> Unit,
    var failStop: Boolean = false,
) : PlayerDeck {
    override val capabilities = PlayerEngineCapabilities()
    val mutableState = MutableStateFlow(PlayerDeckState())
    val mutableEvents = MutableSharedFlow<PlayerDeckEvent>(extraBufferCapacity = 16)
    override val state: StateFlow<PlayerDeckState> = mutableState.asStateFlow()
    override val events: SharedFlow<PlayerDeckEvent> = mutableEvents.asSharedFlow()

    val loadedUris = mutableListOf<String>()
    override var volume: Double = 100.0
    override var muted: Boolean = false
    override var speed: Double = 1.0

    override suspend fun load(
        source: PlayableSource,
        playWhenReady: Boolean,
        uriOverride: String?,
    ): Result<Unit> {
        val uri = uriOverride ?: (source as? PlayableSource.Http)?.uri ?: ""
        loadedUris += uri
        onLoad(this, source, uriOverride)
        return Result.success(Unit)
    }

    override fun play(): Result<Unit> {
        mutableState.value = mutableState.value.copy(playWhenReady = true)
        return Result.success(Unit)
    }

    override fun pause(): Result<Unit> {
        mutableState.value = mutableState.value.copy(playWhenReady = false)
        return Result.success(Unit)
    }

    override fun stop(): Result<Unit> {
        if (failStop) return Result.failure(IllegalStateException("Simulated stop failure"))
        mutableState.value = PlayerDeckState(status = PlayerMediaStatus.Idle)
        return Result.success(Unit)
    }

    override fun seekTo(positionMs: Long): Result<Unit> {
        mutableState.value = mutableState.value.copy(positionMs = positionMs)
        return Result.success(Unit)
    }

    override fun setVolume(volume: Double): Result<Unit> {
        this.volume = volume
        return Result.success(Unit)
    }

    override fun close() {
        mutableState.value = mutableState.value.copy(status = PlayerMediaStatus.Released)
    }
}

private class FakePlayerEngine(
    private val onLoad: suspend (FakePlayerDeck, PlayableSource, String?) -> Unit,
) : PlayerEngine {
    override val id = "fake"
    override val name = "Fake"
    override val capabilities = PlayerEngineCapabilities()
    val createdDecks = mutableListOf<FakePlayerDeck>()

    override fun createDeck(config: PlayerDeckConfig): PlayerDeck =
        FakePlayerDeck(onLoad).also { createdDecks += it }
}

private fun createTestSession(
    systemMedia: SystemMediaSession = NoopSystemMediaSession(),
): PlayerSession {
    val mainDispatcher = Dispatchers.Default.limitedParallelism(1)
    return PlayerSession(
        dispatcher = mainDispatcher,
        createSystemMediaSession = { systemMedia },
        createAudioOutputs = { AudioOutputs.desktop(it) },
        playerCreationDispatcher = mainDispatcher,
    )
}

private suspend fun awaitCondition(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
    withTimeout(timeoutMs.milliseconds) {
        while (!predicate()) {
            delay(15.milliseconds)
        }
    }
}

class PlaybackFixesTest {
    @Test
    fun timelineSettlesPendingSeekOnNearEndEofAndIgnoresStaleEndedOnSeekBack() {
        val clock = TestTimeSource()
        val timeline = PlayerTimelineState(durationMs = 100_000f, timeSource = clock)

        timeline.beginSeek(99_000f)
        assertTrue(timeline.isAwaitingSeek)
        clock += 20.milliseconds
        timeline.updateBackend(
            PlayerDeckState(
                status = PlayerMediaStatus.Ended,
                playWhenReady = false,
                positionMs = 100_000L,
                durationMs = 100_000L,
            ),
        )
        assertFalse(timeline.isAwaitingSeek, "Near-EOF seek must settle immediately when Ended arrives")
        assertEquals(100_000f, timeline.positionMs)

        // Seeking backwards from Ended must NOT clear pendingSeek on a stale Ended at 100s.
        timeline.beginSeek(20_000f)
        assertTrue(timeline.isAwaitingSeek)
        clock += 20.milliseconds
        timeline.updateBackend(
            PlayerDeckState(
                status = PlayerMediaStatus.Ended,
                playWhenReady = false,
                positionMs = 100_000L,
                durationMs = 100_000L,
            ),
        )
        assertTrue(timeline.isAwaitingSeek, "Stale Ended at duration must not settle backward seek")
    }

    @Test
    fun engineFallsBackFromFailingHlsQualityToProgressiveQuality() = runBlocking {
        val session = createTestSession()
        try {
            val hlsUrl = "https://playback.media-streaming.soundcloud.cloud/cbcs/1/aac_160k/playlist.m3u8"
            val mp3Url = "https://cf-media.sndcdn.com/track.128.mp3"
            val hlsUnresolved = MediaQuality(
                id = "aac-160-hls",
                label = "AAC 160 kbps (HLS)",
                uri = "",
                mimeType = "application/vnd.apple.mpegurl",
                bitrate = 160_000,
                isResolved = false,
            )
            val hlsQuality = hlsUnresolved.copy(
                uri = hlsUrl,
                isResolved = true,
                source = PlayableSource.Http(uri = hlsUrl, format = StreamMedia.Http.Format.Hls),
            )
            val mp3Unresolved = MediaQuality(
                id = "mp3-128",
                label = "MP3 128 kbps",
                uri = "",
                mimeType = "audio/mpeg",
                bitrate = 128_000,
                isResolved = false,
            )
            val mp3Resolved = mp3Unresolved.copy(
                uri = mp3Url,
                isResolved = true,
                source = PlayableSource.Http(uri = mp3Url, format = StreamMedia.Http.Format.Progressive),
            )
            var resolveCount = 0
            session.mediaResolver = { media, requested, _ ->
                resolveCount++
                if (requested?.id == mp3Unresolved.id) {
                    media.copy(
                        uri = mp3Url,
                        qualities = listOf(hlsQuality, mp3Resolved),
                        isStreamResolved = true,
                    )
                } else {
                    media.copy(
                        uri = hlsUrl,
                        qualities = listOf(hlsQuality, mp3Unresolved),
                        isStreamResolved = true,
                    )
                }
            }
            val fakeEngine = FakePlayerEngine { deck, _, uriOverride ->
                val uri = uriOverride ?: ""
                if (uri.contains(".m3u8")) {
                    deck.mutableState.value = PlayerDeckState(
                        status = PlayerMediaStatus.Error,
                        uri = uri,
                        errorMessage = "Media Foundation playback error (-1072875836)",
                    )
                } else {
                    deck.mutableState.value = PlayerDeckState(
                        status = PlayerMediaStatus.Ready,
                        uri = uri,
                        durationMs = 180_000L,
                        seekable = true,
                    )
                }
            }
            session.engine.setPlayerEngine(fakeEngine)
            val media = PlayableMedia(
                id = "sc:track1",
                uri = "",
                title = "SoundCloud Track",
                durationMs = 180_000L,
                qualities = listOf(hlsUnresolved, mp3Unresolved),
                isStreamResolved = false,
            )
            session.replaceQueue(listOf(QueueSeed("q1", "Queue", listOf(media))), startPlaying = true)

            awaitCondition {
                val deck = fakeEngine.createdDecks.firstOrNull() ?: return@awaitCondition false
                deck.mutableState.value.status == PlayerMediaStatus.Ready &&
                    deck.mutableState.value.uri == mp3Url &&
                    deck.mutableState.value.playWhenReady
            }

            assertEquals(2, resolveCount, "Initial resolve (HLS) + fallback resolve (MP3)")
            assertEquals("mp3-128", session.qualityFor(session.currentEntryId)?.id)
            assertTrue(session.pendingErrors.isEmpty(), "Fallback should succeed without reporting user errors")
            assertEquals(listOf(hlsUrl, mp3Url), fakeEngine.createdDecks.first().loadedUris)
        } finally {
            session.close()
        }
    }

    @Test
    fun engineDoesNotOverrideManuallyPinnedQuality() = runBlocking {
        val session = createTestSession()
        try {
            val hlsUrl = "https://playback.media-streaming.soundcloud.cloud/cbcs/2/aac_160k/playlist.m3u8"
            val mp3Url = "https://cf-media.sndcdn.com/track2.128.mp3"
            val hlsQuality = MediaQuality(
                id = "aac-160-hls",
                label = "AAC 160 kbps (HLS)",
                uri = hlsUrl,
                mimeType = "application/vnd.apple.mpegurl",
                isResolved = true,
                source = PlayableSource.Http(uri = hlsUrl, format = StreamMedia.Http.Format.Hls),
            )
            val mp3Quality = MediaQuality(
                id = "mp3-128",
                label = "MP3 128 kbps",
                uri = mp3Url,
                mimeType = "audio/mpeg",
                isResolved = true,
                source = PlayableSource.Http(uri = mp3Url, format = StreamMedia.Http.Format.Progressive),
            )
            val fakeEngine = FakePlayerEngine { deck, _, uriOverride ->
                val uri = uriOverride ?: ""
                deck.mutableState.value = PlayerDeckState(
                    status = PlayerMediaStatus.Error,
                    uri = uri,
                    errorMessage = "Media Foundation playback error (-1072875836)",
                )
            }
            session.engine.setPlayerEngine(fakeEngine)
            val media = PlayableMedia(
                id = "sc:track2",
                uri = hlsUrl,
                title = "Pinned Track",
                durationMs = 180_000L,
                qualities = listOf(hlsQuality, mp3Quality),
                isStreamResolved = true,
            )
            session.replaceQueue(listOf(QueueSeed("q1", "Queue", listOf(media))), startPlaying = false)
            session.selectQuality(session.currentEntryId, "aac-160-hls")
            session.play()

            awaitCondition { session.pendingErrors.isNotEmpty() }
            assertEquals(listOf(hlsUrl), fakeEngine.createdDecks.first().loadedUris)
        } finally {
            session.close()
        }
    }

    @Test
    fun engineAdvancesAfterNearEndSeekHitsEndedImmediately() = runBlocking {
        val session = createTestSession()
        try {
            val track1 = PlayableMedia(
                id = "t1",
                uri = "https://example.com/1.mp3",
                title = "Track 1",
                durationMs = 100_000L,
            )
            val track2 = PlayableMedia(
                id = "t2",
                uri = "https://example.com/2.mp3",
                title = "Track 2",
                durationMs = 120_000L,
            )
            val fakeEngine = FakePlayerEngine { deck, _, uriOverride ->
                val uri = uriOverride ?: ""
                val dur = if (uri.endsWith("1.mp3")) 100_000L else 120_000L
                deck.mutableState.value = PlayerDeckState(
                    status = PlayerMediaStatus.Ready,
                    uri = uri,
                    durationMs = dur,
                    seekable = true,
                )
            }
            session.engine.setPlayerEngine(fakeEngine)
            session.replaceQueue(listOf(QueueSeed("q1", "Queue", listOf(track1, track2))), startPlaying = true)
            val firstEntryId = session.currentEntryId

            awaitCondition {
                val deck = fakeEngine.createdDecks.firstOrNull() ?: return@awaitCondition false
                deck.mutableState.value.status == PlayerMediaStatus.Ready && deck.mutableState.value.playWhenReady
            }

            // Seek to 99s of a 100s track and immediately deliver Ended (< 350ms seek suppress window).
            session.seekTo(99_000f, firstEntryId)
            val deck = fakeEngine.createdDecks.first()
            deck.mutableState.value = deck.mutableState.value.copy(
                status = PlayerMediaStatus.Ended,
                playWhenReady = false,
                positionMs = 100_000L,
            )
            deck.mutableEvents.tryEmit(PlayerDeckEvent.MediaEnded)

            awaitCondition { session.currentMedia?.id == "t2" }
            assertEquals("t2", session.currentMedia?.id)
            assertTrue(session.isPlaying)
        } finally {
            session.close()
        }
    }

    @Test
    fun repeatAllDoesNotWrapWhileNextCursorExists() = runBlocking {
        val session = createTestSession()
        try {
            val track1 = PlayableMedia(id = "t1", uri = "https://example.com/1.mp3", title = "Track 1")
            val track2 = PlayableMedia(id = "t2", uri = "https://example.com/2.mp3", title = "Track 2")
            session.replaceQueue(listOf(QueueSeed("q1", "Queue", listOf(track1, track2))), startPlaying = false)
            val firstId = session.entries[0].id
            val lastId = session.entries[1].id

            session.repeatMode = RepeatMode.All
            session.setQueueHasMorePages("q1", hasMore = true)

            assertEquals(null, session.nextEntryId(lastId))
            assertEquals(null, session.previousEntryId(firstId))

            session.repeatMode = RepeatMode.One
            assertEquals(firstId, session.nextEntryId(lastId))

            session.repeatMode = RepeatMode.All
            session.setQueueHasMorePages("q1", hasMore = false)

            assertEquals(firstId, session.nextEntryId(lastId))
            assertEquals(lastId, session.previousEntryId(firstId))
        } finally {
            session.close()
        }
    }

    @Test
    fun appendQueueGroupAddsNamedRadioQueueAndAdvancesAcrossBoundary() = runBlocking {
        val session = createTestSession()
        try {
            val albumTrack1 = PlayableMedia(id = "ext:t1", uri = "https://example.com/1.mp3", title = "Song 1")
            val albumTrack2 = PlayableMedia(id = "ext:t2", uri = "https://example.com/2.mp3", title = "Song 2")
            val radioTrack1 = PlayableMedia(id = "ext:r1", uri = "https://example.com/r1.mp3", title = "Radio 1")
            val radioTrack2 = PlayableMedia(id = "ext:r2", uri = "https://example.com/r2.mp3", title = "Radio 2")
            val album = Album(id = "alb-1", title = "Abbey Road")
            val radio = Radio(id = "rad-1", title = "Provider Mix")

            session.replaceQueue(
                seeds = listOf(
                    QueueSeed(
                        id = "q-album",
                        title = album.title,
                        items = listOf(albumTrack1, albumTrack2),
                        source = QueueSource.Media(extensionId = "ext", item = album),
                    ),
                ),
                startPlaying = false,
            )
            val initialGen = session.queueGeneration
            val initialStructureGen = session.queueStructureGeneration
            val lastAlbumEntryId = session.entries.last().id

            assertEquals(null, session.nextEntryId(lastAlbumEntryId))

            val appended = session.appendQueueGroup(
                QueueSeed(
                    id = "q-radio",
                    title = "Abbey Road's Radio",
                    items = listOf(radioTrack1, radioTrack2),
                    source = QueueSource.Media(extensionId = "ext", item = radio, title = "Abbey Road's Radio"),
                    hasMorePages = true,
                ),
            )
            assertTrue(appended)
            assertEquals(initialGen, session.queueGeneration, "Appending a radio queue must not reset queueGeneration")
            assertTrue(session.queueStructureGeneration > initialStructureGen)
            assertEquals(2, session.queues.size)
            assertEquals("Abbey Road's Radio", session.queues[1].title)
            assertTrue(session.queues[1].hasMorePages)

            val firstRadioEntryId = session.queues[1].entries.first().id
            assertEquals(firstRadioEntryId, session.nextEntryId(lastAlbumEntryId))
            assertEquals("Abbey Road's Radio", session.sourceFor(firstRadioEntryId)?.title)

            // Duplicate queue IDs are ignored.
            assertFalse(
                session.appendQueueGroup(
                    QueueSeed(id = "q-radio", title = "Duplicate", items = listOf(radioTrack1)),
                ),
            )
        } finally {
            session.close()
        }
    }

    @Test
    fun autoRadioSeedPrefersAlbumOrPlaylistOtherwiseLastSong() {
        val lastTrack = Track(id = "t-last", title = "Midnight City")
        val lastEntry = QueueEntry(
            id = 42,
            media = PlayableMedia(
                id = "ext:t-last",
                uri = "",
                title = lastTrack.title,
                extensionId = "ext",
                sourceTrack = lastTrack,
                isStreamResolved = false,
            ),
        )

        val album = Album(id = "alb-1", title = "Hurry Up, We're Dreaming")
        val albumSeed = resolveAutoRadioSeed(lastEntry, QueueSource.Media("ext", album))
        assertEquals("Hurry Up, We're Dreaming's Radio", albumSeed?.radioName)
        assertEquals(album, albumSeed?.primaryItem)
        assertEquals(true, albumSeed?.seedIsContainer)

        val playlist = Playlist(id = "pl-1", title = "Night Drive")
        val playlistSeed = resolveAutoRadioSeed(lastEntry, QueueSource.Media("ext", playlist))
        assertEquals("Night Drive's Radio", playlistSeed?.radioName)
        assertEquals(playlist, playlistSeed?.primaryItem)
        assertEquals(true, playlistSeed?.seedIsContainer)

        val singleSeed = resolveAutoRadioSeed(lastEntry, QueueSource.SingleTrack("ext", lastTrack))
        assertEquals("Midnight City's Radio", singleSeed?.radioName)
        assertEquals(lastTrack, singleSeed?.primaryItem)
        assertEquals(false, singleSeed?.seedIsContainer)

        val artist = Artist(id = "art-1", name = "M83")
        val artistSeed = resolveAutoRadioSeed(lastEntry, QueueSource.Media("ext", artist))
        assertEquals("Midnight City's Radio", artistSeed?.radioName)
        assertEquals(lastTrack, artistSeed?.primaryItem)
        assertEquals(artist, artistSeed?.fallbackContext)
        assertEquals(false, artistSeed?.seedIsContainer)

        val radio = Radio(id = "rad-1", title = "Old Radio")
        val exhaustedRadioSeed = resolveAutoRadioSeed(lastEntry, QueueSource.Media("ext", radio))
        assertEquals("Midnight City's Radio", exhaustedRadioSeed?.radioName)
        assertEquals(lastTrack, exhaustedRadioSeed?.primaryItem)
        assertEquals(null, exhaustedRadioSeed?.fallbackContext)
        assertEquals(false, exhaustedRadioSeed?.seedIsContainer)

        assertEquals("Radio", formatRadioQueueTitle("   "))
    }

    @Test
    fun radioTrackFilterRemovesRadioedTrackAcrossIdsIsrcSignatureAndPages() {
        val artist = Artist(id = "a1", name = "M83")
        val partialTrack = Track(
            id = "partial-id",
            title = "Midnight City",
            artists = listOf(artist),
            durationMs = 243_000L,
        )
        val loadedTrack = partialTrack.copy(
            id = "canonical-id",
            isrc = "FR9W11106810",
        )
        val earlierQueuedTrack = Track(
            id = "earlier-1",
            title = "Intro",
            artists = listOf(artist),
            durationMs = 262_000L,
        )

        val filter = RadioTrackFilter(
            initialTracks = listOf(earlierQueuedTrack, partialTrack),
            matchBySignatureTracks = listOf(partialTrack, loadedTrack),
        )

        val sameByPartialId = Track(id = "partial-id", title = "Midnight City", artists = listOf(artist))
        val sameByCanonicalId = Track(id = "canonical-id", title = "Midnight City", artists = listOf(artist))
        val sameByIsrc = Track(
            id = "other-edition-id",
            title = "Midnight City - Remastered",
            artists = listOf(artist),
            isrc = "fr9w11106810",
        )
        val sameBySignatureAltVideoId = Track(
            id = "yt-video-id",
            title = "  midnight city ",
            artists = listOf(Artist(id = "a2", name = "m83")),
            durationMs = 245_000L,
        )
        val remixDifferentTitle = Track(
            id = "remix-1",
            title = "Midnight City (Eric Prydz Private Remix)",
            artists = listOf(artist),
            durationMs = 361_000L,
        )
        val freshSong = Track(
            id = "fresh-1",
            title = "Wait",
            artists = listOf(artist),
            durationMs = 343_000L,
        )
        val duplicateFreshSong = freshSong.copy()

        val page1 = filter.filterFresh(
            listOf(
                sameByPartialId,
                sameByCanonicalId,
                sameByIsrc,
                sameBySignatureAltVideoId,
                earlierQueuedTrack,
                freshSong,
                duplicateFreshSong,
                remixDifferentTitle,
            ),
        )
        assertEquals(listOf("fresh-1", "remix-1"), page1.map { it.id })

        val page2Song = Track(id = "fresh-2", title = "Outro", artists = listOf(artist), durationMs = 247_000L)
        val page2 = filter.filterFresh(
            listOf(
                sameByCanonicalId,
                sameBySignatureAltVideoId,
                freshSong,
                page2Song,
            ),
        )
        assertEquals(listOf("fresh-2"), page2.map { it.id })
    }

    @Test
    fun finishTransitionAdvancesSelectionAndSystemMediaEvenWhenOutgoingStopFails() = runBlocking {
        val systemMedia = RecordingSystemMediaSession()
        val session = createTestSession(systemMedia)
        try {
            val uri1 = "https://example.test/survivalism.flac"
            val uri2 = "https://example.test/good-soldier.flac"
            val fakeEngine = FakePlayerEngine { deck, _, uriOverride ->
                val uri = uriOverride ?: ""
                deck.mutableState.value = PlayerDeckState(
                    status = PlayerMediaStatus.Ready,
                    uri = uri,
                    durationMs = 1_000L,
                    positionMs = 0L,
                    seekable = true,
                )
            }
            session.engine.setPlayerEngine(fakeEngine)
            val track1 = PlayableMedia(id = "t1", uri = uri1, title = "Survivalism", durationMs = 1_000L)
            val track2 = PlayableMedia(id = "t2", uri = uri2, title = "The Good Soldier", durationMs = 1_000L)
            session.replaceQueue(listOf(QueueSeed("q1", "Year Zero", listOf(track1, track2))), startPlaying = true)

            // Wait for track 1 to play and preload track 2 onto the standby deck.
            awaitCondition {
                fakeEngine.createdDecks.size == 2 &&
                    fakeEngine.createdDecks[0].mutableState.value.playWhenReady &&
                    fakeEngine.createdDecks[1].mutableState.value.uri == uri2 &&
                    fakeEngine.createdDecks[1].mutableState.value.status == PlayerMediaStatus.Ready
            }

            val outgoingDeck = fakeEngine.createdDecks[0]
            val incomingDeck = fakeEngine.createdDecks[1]
            outgoingDeck.failStop = true

            // End track 1 so finishTransition promotes track 2 while outgoing.stop() fails.
            outgoingDeck.mutableState.value = outgoingDeck.mutableState.value.copy(
                status = PlayerMediaStatus.Ended,
                positionMs = 1_000L,
            )
            outgoingDeck.mutableEvents.tryEmit(PlayerDeckEvent.MediaEnded)

            awaitCondition {
                session.currentMedia?.id == "t2" &&
                    incomingDeck.mutableState.value.playWhenReady &&
                    systemMedia.updates.lastOrNull()?.media?.id == "t2"
            }

            assertEquals("t2", session.currentMedia?.id)
            assertEquals("t2", systemMedia.updates.last().media?.id)
            assertTrue(incomingDeck.mutableState.value.playWhenReady)
            assertTrue(incomingDeck.volume > 0.0)
            assertFalse(outgoingDeck.mutableState.value.playWhenReady)
            assertEquals(0.0, outgoingDeck.volume)
        } finally {
            session.close()
        }
    }

    @Test
    fun selectImmediatelyPausesAndMutesOutgoingDeckWhilePreloadCancels() = runBlocking {
        val session = createTestSession()
        try {
            val uri1 = "https://example.test/track1.flac"
            val uri2 = "https://example.test/track2.flac"
            val uri3 = "https://example.test/track3.flac"
            val preloadStarted = CompletableDeferred<Unit>()
            val allowPreloadExit = CompletableDeferred<Unit>()
            val fakeEngine = FakePlayerEngine { deck, _, uriOverride ->
                val uri = uriOverride ?: ""
                if (uri == uri2) {
                    preloadStarted.complete(Unit)
                    try {
                        allowPreloadExit.await()
                    } finally {
                        // Ensure the preload takes an explicit suspension cycle to unwind.
                    }
                }
                deck.mutableState.value = PlayerDeckState(
                    status = PlayerMediaStatus.Ready,
                    uri = uri,
                    durationMs = 1_000L,
                    positionMs = 0L,
                    seekable = true,
                )
            }
            session.engine.setPlayerEngine(fakeEngine)
            val track1 = PlayableMedia(id = "t1", uri = uri1, title = "Track 1", durationMs = 1_000L)
            val track2 = PlayableMedia(id = "t2", uri = uri2, title = "Track 2", durationMs = 1_000L)
            val track3 = PlayableMedia(id = "t3", uri = uri3, title = "Track 3", durationMs = 1_000L)
            session.replaceQueue(listOf(QueueSeed("q1", "Queue", listOf(track1, track2, track3))), startPlaying = true)

            awaitCondition {
                fakeEngine.createdDecks.isNotEmpty() &&
                    fakeEngine.createdDecks[0].mutableState.value.playWhenReady &&
                    preloadStarted.isCompleted
            }

            val outgoingDeck = fakeEngine.createdDecks[0]
            val entry3Id = session.entries[2].id
            session.selectEntry(entry3Id)

            assertFalse(outgoingDeck.mutableState.value.playWhenReady, "Outgoing deck must pause immediately on select")
            assertEquals(0.0, outgoingDeck.volume, "Outgoing deck must mute immediately on select")

            allowPreloadExit.complete(Unit)
            awaitCondition {
                session.currentEntryId == entry3Id &&
                    fakeEngine.createdDecks.any {
                        it.mutableState.value.uri == uri3 && it.mutableState.value.playWhenReady
                    }
            }
        } finally {
            session.close()
        }
    }

    @Test
    fun deckErrorThrowablePreservesCodeAndComposeErrorSummaryAvoidsDuplicateSuffix() {
        val err = deckErrorThrowable(
            PlayerDeckEvent.Error(
                code = "media3-1003",
                message = "Unexpected runtime error: StuckPlayerException: Player stuck playing (ERROR_CODE_TIMEOUT)",
            ),
        )
        assertEquals(
            "Unexpected runtime error: StuckPlayerException: Player stuck playing (ERROR_CODE_TIMEOUT) [media3-1003]",
            err.message,
        )

        val alreadyTagged = deckErrorThrowable(
            PlayerDeckEvent.Error(
                code = "media3-1003",
                message = "Timeout [media3-1003]",
            ),
        )
        assertEquals("Timeout [media3-1003]", alreadyTagged.message)

        assertEquals(
            "id-56: Unexpected runtime error",
            composeErrorSummary(
                fallbackTitle = "id-56: Unexpected runtime error",
                rawText = "Unexpected runtime error",
            ),
        )
        assertEquals(
            "id-56: Unexpected runtime error: StuckPlayerException (ERROR_CODE_TIMEOUT) [media3-1003]",
            composeErrorSummary(
                fallbackTitle = "id-56: Unexpected runtime error: StuckPlayerException (ERROR_CODE_TIMEOUT) [media3-1003]",
                rawText = "Unexpected runtime error: StuckPlayerException (ERROR_CODE_TIMEOUT) [media3-1003]",
            ),
        )
    }
}
