package dev.brahmkshatriya.echo.app.extensions

import androidx.compose.runtime.snapshotFlow
import dev.brahmkshatriya.echo.app.playback.PlayerSession
import dev.brahmkshatriya.echo.app.playback.SubtitleCue
import dev.brahmkshatriya.echo.app.playback.parseSubtitles
import dev.brahmkshatriya.echo.host.EchoEffectivePermissions
import dev.brahmkshatriya.echo.host.EchoPermissionEnforcer
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.SkipBehavior
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

private const val MAX_CHAPTER_CACHE_ENTRIES = 64
private const val MAX_SUBTITLE_CACHE_ENTRIES = 32
private const val CHAPTER_AUTO_SKIP_POLL_MS = 250L
private const val MAX_SUBTITLE_REDIRECTS = 5
private const val MAX_SUBTITLE_BYTES = 8 * 1024 * 1024
private val SUBTITLE_REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

/**
 * Coordinates track chapter loading + automatic [SkipBehavior.Skip] handling and timed
 * [StreamMedia.Subtitle] fetching/caching for [ExtensionPlaybackBridge].
 */
internal class ExtensionTrackExtrasCoordinator(
    private val extensions: ExtensionComponent,
    private val session: PlayerSession,
    private val scope: CoroutineScope,
) {
    private val cacheLock = Mutex()
    private val chapterCache = LinkedHashMap<String, List<Chapter>>()
    private val subtitleCache = LinkedHashMap<String, List<SubtitleCue>>()
    private var autoSkipJob: Job? = null
    private val subtitleHttpClientLazy = lazy {
        HttpClient {
            followRedirects = false
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 20_000L
                connectTimeoutMillis = 10_000L
            }
        }
    }
    private val subtitleHttpClient: HttpClient
        get() = subtitleHttpClientLazy.value

    fun attach() {
        autoSkipJob?.cancel()
        autoSkipJob = scope.launch {
            snapshotFlow {
                val entryId = session.currentEntryId
                val media = session.mediaFor(entryId)
                if (entryId < 0 || media == null || !media.isStreamResolved) {
                    null
                } else {
                    Triple(entryId, media.extensionId, media.sourceTrack?.id)
                }
            }.distinctUntilChanged().collectLatest { key ->
                val [entryId, extensionId, trackId] = key ?: return@collectLatest
                if (extensionId == null || trackId == null) return@collectLatest
                val track = withContext(extensions.uiDispatcher) {
                    session.mediaFor(entryId)?.sourceTrack
                } ?: return@collectLatest
                monitorEntryChaptersForAutoSkip(entryId, extensionId, track)
            }
        }
    }

    fun close() {
        autoSkipJob?.cancel()
        autoSkipJob = null
        if (subtitleHttpClientLazy.isInitialized()) {
            try {
                subtitleHttpClientLazy.value.close()
            } catch (_: Throwable) {
            }
        }
    }

    suspend fun loadChapters(extensionId: String, track: Track): List<Chapter> {
        val cacheKey = "$extensionId:${track.id}"
        cacheLock.withLock {
            chapterCache[cacheKey]?.let { return it }
        }
        val handle = extensions.getExtensionSnapshot(extensionId)?.handle
            ?: extensions.get(extensionId)?.handle
            ?: return emptyList()
        if (Capability.TrackChapters !in handle.capabilities) return emptyList()
        val loaded = withContext(extensions.dispatcher) {
            runCatchingNonCancellation { handle.loadTrackChapters(track) }
                .getOrElse { emptyList() }
                .filter { it.startMs >= 0L }
                .sortedBy { it.startMs }
        }
        cacheLock.withLock {
            if (chapterCache.size >= MAX_CHAPTER_CACHE_ENTRIES) {
                chapterCache.keys.firstOrNull()?.let(chapterCache::remove)
            }
            chapterCache[cacheKey] = loaded
        }
        return loaded
    }

    suspend fun loadSubtitleCues(
        extensionId: String,
        track: Track,
        streamable: Streamable,
    ): List<SubtitleCue> {
        val cacheKey = "$extensionId:${track.id}:${streamable.id}"
        cacheLock.withLock {
            subtitleCache[cacheKey]?.let { return it }
        }
        val ext = extensions.getExtensionSnapshot(extensionId)
            ?: extensions.get(extensionId)
            ?: return emptyList()
        val handle = ext.handle ?: return emptyList()
        if (Capability.TrackStream !in handle.capabilities) return emptyList()
        val effectivePermissions = EchoPermissionEnforcer.resolve(
            declared = ext.entry.permissions,
            policy = ext.permissionPolicy,
        )
        val cues = withContext(extensions.dispatcher) {
            val resolved = handle.resolveStream(track, streamable) as? StreamMedia.Subtitle
                ?: return@withContext emptyList()
            val bodyText = fetchSubtitleWithPermissions(
                extensionId = extensionId,
                effective = effectivePermissions,
                initialUrl = resolved.url,
                initialHeaders = resolved.headers,
            )
            parseSubtitles(bodyText, resolved.format)
        }
        cacheLock.withLock {
            if (subtitleCache.size >= MAX_SUBTITLE_CACHE_ENTRIES) {
                subtitleCache.keys.firstOrNull()?.let(subtitleCache::remove)
            }
            subtitleCache[cacheKey] = cues
        }
        return cues
    }

    private suspend fun fetchSubtitleWithPermissions(
        extensionId: String,
        effective: EchoEffectivePermissions,
        initialUrl: String,
        initialHeaders: Map<String, String>,
    ): String {
        var currentUrl = initialUrl
        var headers = initialHeaders.entries.map { it.key to it.value }
        for (hop in 0..MAX_SUBTITLE_REDIRECTS) {
            EchoPermissionEnforcer.checkHttpUrl(extensionId, effective, currentUrl)
            val response = subtitleHttpClient.get(currentUrl) {
                headers.forEach { [k, v] -> header(k, v) }
            }
            val statusCode = response.status.value
            val location = response.headers[HttpHeaders.Location]
            if (statusCode in SUBTITLE_REDIRECT_CODES && location != null) {
                try {
                    response.bodyAsChannel().cancel()
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
                if (hop == MAX_SUBTITLE_REDIRECTS) {
                    error("Too many HTTP redirects while fetching subtitle")
                }
                val nextUrl = resolveSubtitleRedirectUrl(currentUrl, location)
                    ?: error("Invalid subtitle redirect Location: '$location'")
                if (!isSameOrigin(currentUrl, nextUrl)) {
                    headers = stripCrossOriginSubtitleHeaders(headers)
                }
                currentUrl = nextUrl
                continue
            }
            if (!response.status.isSuccess()) {
                error("Failed to fetch subtitle (HTTP $statusCode)")
            }
            return readBoundedSubtitleText(response.bodyAsChannel())
        }
        error("Too many HTTP redirects while fetching subtitle")
    }

    private suspend fun monitorEntryChaptersForAutoSkip(
        entryId: Int,
        extensionId: String,
        track: Track,
    ) {
        val chapters = loadChapters(extensionId, track)
        val autoSkipChapters = chapters.filter { chapter ->
            val endMs = chapter.endMs
            chapter.skip == SkipBehavior.Skip && endMs != null && endMs > chapter.startMs
        }
        if (autoSkipChapters.isEmpty()) return
        val skippedSegments = hashSetOf<Pair<Long, Long>>()
        snapshotFlow {
            session.currentEntryId == entryId && session.isPlaying
        }.distinctUntilChanged().collectLatest { playing ->
            if (!playing) return@collectLatest
            pollChaptersWhilePlaying(entryId, autoSkipChapters, skippedSegments)
        }
    }

    private suspend fun pollChaptersWhilePlaying(
        entryId: Int,
        autoSkipChapters: List<Chapter>,
        skippedSegments: MutableSet<Pair<Long, Long>>,
    ) {
        while (currentCoroutineContext().isActive) {
            val shouldSkipTo = withContext(extensions.uiDispatcher) {
                if (session.currentEntryId != entryId || !session.isPlaying) return@withContext null
                val timeline = session.timelineForOrNull(entryId) ?: return@withContext null
                if (timeline.isSeeking) return@withContext null
                val posMs = timeline.positionMs.toLong()
                val match = autoSkipChapters.firstOrNull { ch ->
                    val end = ch.endMs ?: return@firstOrNull false
                    posMs in ch.startMs until end && (ch.startMs to end) !in skippedSegments
                } ?: return@withContext null
                val end = match.endMs ?: return@withContext null
                skippedSegments += (match.startMs to end)
                end
            }
            if (shouldSkipTo != null) {
                withContext(extensions.uiDispatcher) {
                    if (session.currentEntryId == entryId) {
                        session.seekTo(shouldSkipTo.toFloat(), entryId)
                    }
                }
            }
            delay(CHAPTER_AUTO_SKIP_POLL_MS.milliseconds)
        }
    }
}

private fun resolveSubtitleRedirectUrl(currentUrl: String, location: String): String? {
    val trimmed = location.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return trimmed
    }
    val base = runCatching { Url(currentUrl) }.getOrNull() ?: return null
    val scheme = base.protocol.name
    val portSuffix = if (base.specifiedPort != 0 && base.specifiedPort != base.protocol.defaultPort) {
        ":${base.specifiedPort}"
    } else {
        ""
    }
    if (trimmed.startsWith("//")) return "$scheme:$trimmed"
    if (trimmed.startsWith("/")) return "$scheme://${base.host}$portSuffix$trimmed"
    val basePath = base.encodedPath.substringBeforeLast('/', "")
    return "$scheme://${base.host}$portSuffix$basePath/$trimmed"
}

private fun isSameOrigin(first: String, second: String): Boolean {
    val a = runCatching { Url(first) }.getOrNull() ?: return false
    val b = runCatching { Url(second) }.getOrNull() ?: return false
    return a.protocol.name.equals(b.protocol.name, ignoreCase = true) &&
        a.host.equals(b.host, ignoreCase = true) &&
        a.port == b.port
}

private fun stripCrossOriginSubtitleHeaders(headers: List<Pair<String, String>>): List<Pair<String, String>> =
    headers.filterNot { [name, _] ->
        name.equals(HttpHeaders.Authorization, ignoreCase = true) ||
            name.equals(HttpHeaders.ProxyAuthorization, ignoreCase = true) ||
            name.equals(HttpHeaders.Cookie, ignoreCase = true)
    }

private suspend fun readBoundedSubtitleText(channel: ByteReadChannel): String {
    val chunk = ByteArray(16 * 1024)
    val out = ArrayList<ByteArray>()
    var total = 0
    while (true) {
        val read = channel.readAvailable(chunk, 0, chunk.size)
        if (read < 0) break
        if (read == 0) continue
        total += read
        if (total > MAX_SUBTITLE_BYTES) {
            channel.cancel()
            error("Subtitle response exceeded ${MAX_SUBTITLE_BYTES / (1024 * 1024)} MiB limit")
        }
        out.add(chunk.copyOf(read))
    }
    val combined = ByteArray(total)
    var pos = 0
    for (part in out) {
        part.copyInto(combined, destinationOffset = pos)
        pos += part.size
    }
    return combined.decodeToString()
}
