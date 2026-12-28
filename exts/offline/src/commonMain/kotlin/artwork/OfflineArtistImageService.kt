package dev.brahmkshatriya.echo.offline.artwork

import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.offline.CachedArtistImage
import dev.brahmkshatriya.echo.offline.IndexedArtist
import dev.brahmkshatriya.echo.offline.audio.ExtractedArtwork
import dev.brahmkshatriya.echo.offline.audio.detectImageMimeTypeOrNull
import dev.brahmkshatriya.echo.offline.audio.fnv1a64Hex
import dev.brahmkshatriya.echo.offline.scanner.OfflineMetadataNormalizer
import dev.brahmkshatriya.echo.offline.storage.OfflineCoverCache
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.encodeURLQueryComponent
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Fetches high-resolution artist portraits from Deezer's free public search API (no API key
 * required) and caches both the lookup metadata (in [OfflineDatabase]) and downloaded image bytes
 * (in [OfflineCoverCache]) so portraits stay available offline and never block feed rendering.
 */
class OfflineArtistImageService(
    private val database: OfflineDatabase,
    private val coverCache: OfflineCoverCache,
    private val httpClient: HttpClient?,
    private val isOnline: () -> Boolean = { true },
    private val isEnabled: () -> Boolean = { true },
    private val onImagesUpdated: suspend () -> Unit = {},
) {
    private val cacheLock = Mutex()
    private val queueLock = Mutex()
    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + Dispatchers.Default)

    private var hydrated: Boolean = false
    private val memoryCache = HashMap<String, CachedArtistImage>()
    private val pendingQueue = ArrayDeque<Pair<String, String>>()
    private val queuedOrInFlight = HashSet<String>()
    private var workerJob: Job? = null
    @Volatile
    private var isActive: Boolean = false

    @Volatile
    private var rateLimitedUntilMs: Long = 0L

    suspend fun ensureHydrated() {
        cacheLock.withLock {
            if (hydrated) return
            val all = runCatchingNonCancellation { database.loadAllArtistImages() }.getOrDefault(emptyMap())
            memoryCache.clear()
            memoryCache.putAll(all)
            hydrated = true
        }
    }

    /**
     * Resolves an already-cached artist portrait immediately without blocking on network I/O.
     * When uncached (or negative cache expired), schedules a background fetch if enabled & online.
     */
    suspend fun resolveCachedOrEnqueue(artistId: String, artistName: String): ImageSource? {
        if (!isEnabled() || httpClient == null) return null
        ensureHydrated()
        val cached = cacheLock.withLock { memoryCache[artistId] }
        if (cached != null) {
            resolveCachedSource(cached)?.let { return it }
            val expired = (offlineNowMs() - cached.fetchedAtMs) >= NEGATIVE_CACHE_TTL_MS
            if (!expired) return null
        }
        enqueue(artistId, artistName)
        return null
    }

    /**
     * Resolves a cached artist portrait, or attempts a bounded on-demand lookup when opening an
     * artist detail page so the user immediately sees the artist's portrait.
     */
    suspend fun resolveOrFetchNow(artistId: String, artistName: String): ImageSource? {
        if (!isEnabled() || httpClient == null) return null
        ensureHydrated()
        val cached = cacheLock.withLock { memoryCache[artistId] }
        if (cached != null) {
            resolveCachedSource(cached)?.let { return it }
            val expired = (offlineNowMs() - cached.fetchedAtMs) >= NEGATIVE_CACHE_TTL_MS
            if (!expired) return null
        }
        if (!isOnline() || isSkippedArtistName(artistName) || isRateLimitedNow()) return null
        val outcome = withTimeoutOrNull(ON_DEMAND_TIMEOUT_MS.milliseconds) {
            fetchAndCacheArtist(artistId, artistName)
        } ?: return null
        return outcome.entry?.let { resolveCachedSource(it) }
    }

    /** Schedules background portrait lookups for [artists], prioritizing top artists first (bounded). */
    suspend fun enqueueArtists(artists: List<IndexedArtist>) {
        if (!isEnabled() || httpClient == null || artists.isEmpty() || isRateLimitedNow()) return
        ensureHydrated()
        val now = offlineNowMs()
        val toFetch = cacheLock.withLock {
            artists.asSequence()
                .filter { artist ->
                    if (isSkippedArtistName(artist.name)) return@filter false
                    val existing = memoryCache[artist.id] ?: return@filter true
                    existing.coverKey == null &&
                        existing.imageUrl == null &&
                        (now - existing.fetchedAtMs) >= NEGATIVE_CACHE_TTL_MS
                }
                .take(MAX_PREFETCH_QUEUE_SIZE)
                .map { it.id to it.name }
                .toList()
        }
        if (toFetch.isEmpty()) return
        queueLock.withLock {
            for (pair in toFetch) {
                if (pendingQueue.size >= MAX_PREFETCH_QUEUE_SIZE) break
                if (queuedOrInFlight.add(pair.first)) {
                    pendingQueue.addLast(pair)
                }
            }
            if (isActive && pendingQueue.isNotEmpty() && (workerJob == null || workerJob?.isActive != true)) {
                workerJob = launchWorker()
            }
        }
    }

    suspend fun setActive(active: Boolean) {
        val jobToCancel = queueLock.withLock {
            if (isActive == active) return
            isActive = active
            if (active) {
                if (pendingQueue.isNotEmpty() && !isRateLimitedNow() && (workerJob == null || workerJob?.isActive != true)) {
                    workerJob = launchWorker()
                }
                null
            } else {
                workerJob.also { workerJob = null }
            }
        }
        jobToCancel?.cancelAndJoin()
    }

    suspend fun clearCache() {
        val jobToCancel = queueLock.withLock {
            pendingQueue.clear()
            queuedOrInFlight.clear()
            workerJob.also { workerJob = null }
        }
        jobToCancel?.cancelAndJoin()
        rateLimitedUntilMs = 0L
        cacheLock.withLock {
            memoryCache.clear()
            hydrated = true
        }
        coverCache.deleteKeysWithPrefix(ARTIST_COVER_PREFIX)
        database.clearArtistImages()
    }

    suspend fun close() {
        setActive(false)
        scopeJob.cancelAndJoin()
    }

    private fun isRateLimitedNow(): Boolean = offlineNowMs() < rateLimitedUntilMs

    private suspend fun enqueue(artistId: String, artistName: String) {
        if (isSkippedArtistName(artistName) || isRateLimitedNow()) return
        queueLock.withLock {
            if (pendingQueue.size >= MAX_PREFETCH_QUEUE_SIZE) return
            if (!queuedOrInFlight.add(artistId)) return
            pendingQueue.addLast(artistId to artistName)
            if (isActive && (workerJob == null || workerJob?.isActive != true)) {
                workerJob = launchWorker()
            }
        }
    }

    private fun launchWorker(): Job = scope.launch {
        var resolvedSinceNotify = 0
        var consecutiveQuotaHits = 0
        var lastNotifyMs = offlineNowMs()
        try {
            while (isEnabled() && isOnline() && !isRateLimitedNow()) {
                val next = queueLock.withLock { pendingQueue.removeFirstOrNull() } ?: break
                val outcome = processQueuedArtist(next.first, next.second)
                if (outcome.rateLimited) {
                    consecutiveQuotaHits++
                    if (consecutiveQuotaHits >= MAX_CONSECUTIVE_QUOTA_ERRORS) {
                        rateLimitedUntilMs = offlineNowMs() + QUOTA_COOLDOWN_MS
                        clearPendingQueue()
                        break
                    }
                    delay((QUOTA_BACKOFF_BASE_MS * consecutiveQuotaHits).milliseconds)
                    continue
                }
                consecutiveQuotaHits = 0
                if (outcome.updated) {
                    resolvedSinceNotify++
                    val now = offlineNowMs()
                    val shouldNotify = resolvedSinceNotify >= NOTIFY_BATCH_SIZE &&
                        (now - lastNotifyMs) >= MIN_NOTIFY_INTERVAL_MS
                    if (shouldNotify) {
                        resolvedSinceNotify = 0
                        lastNotifyMs = now
                        runCatchingNonCancellation { onImagesUpdated() }
                    }
                }
                delay(REQUEST_PACING_MS.milliseconds)
            }
            if (!isEnabled() || !isOnline()) {
                clearPendingQueue()
            }
        } finally {
            if (resolvedSinceNotify > 0 && this@OfflineArtistImageService.isActive) {
                runCatchingNonCancellation { onImagesUpdated() }
            }
        }
    }

    private data class ArtistFetchOutcome(
        val entry: CachedArtistImage? = null,
        val rateLimited: Boolean = false,
    ) {
        val updated: Boolean
            get() = entry != null && (entry.coverKey != null || entry.imageUrl != null)
    }

    private suspend fun processQueuedArtist(artistId: String, artistName: String): ArtistFetchOutcome = try {
        fetchAndCacheArtist(artistId, artistName)
    } finally {
        withContext(NonCancellable) {
            queueLock.withLock { queuedOrInFlight.remove(artistId) }
        }
    }

    private suspend fun clearPendingQueue() {
        withContext(NonCancellable) {
            queueLock.withLock {
                pendingQueue.clear()
                queuedOrInFlight.clear()
            }
        }
    }

    private suspend fun fetchAndCacheArtist(artistId: String, artistName: String): ArtistFetchOutcome {
        val client = httpClient ?: return ArtistFetchOutcome()
        val lookup = queryDeezerArtistImageUrl(client, artistName)
        return when (lookup) {
            DeezerLookupOutcome.RateLimited -> ArtistFetchOutcome(rateLimited = true)
            DeezerLookupOutcome.Failed -> ArtistFetchOutcome()
            is DeezerLookupOutcome.Resolved -> {
                val now = offlineNowMs()
                val imageUrl = lookup.imageUrl
                val coverKey = if (imageUrl != null) downloadAndCachePortrait(client, imageUrl) else null
                val entry = CachedArtistImage(
                    artistId = artistId,
                    artistName = artistName,
                    imageUrl = imageUrl,
                    coverKey = coverKey,
                    fetchedAtMs = now,
                )
                cacheLock.withLock { memoryCache[artistId] = entry }
                runCatchingNonCancellation { database.upsertArtistImage(entry) }
                ArtistFetchOutcome(entry = entry)
            }
        }
    }

    private suspend fun resolveCachedSource(entry: CachedArtistImage): ImageSource? {
        val key = entry.coverKey
        if (key != null && coverCache.exists(key)) {
            coverCache.resolveImageSource(key)?.let { return it }
        }
        val url = entry.imageUrl?.takeIf { isValidDeezerArtistImageUrl(it) } ?: return null
        return ImageSource.Url(url)
    }

    private suspend fun downloadAndCachePortrait(client: HttpClient, imageUrl: String): String? {
        return runCatchingNonCancellation {
            val bytes = client.prepareGet(imageUrl).execute { response ->
                if (!response.status.isSuccess()) return@execute null
                val declaredLen = response.contentLength()
                if (declaredLen != null && (declaredLen <= 0L || declaredLen > MAX_PORTRAIT_BYTES.toLong())) {
                    return@execute null
                }
                readBoundedBytes(response.bodyAsChannel(), MAX_PORTRAIT_BYTES)
            } ?: return@runCatchingNonCancellation null
            if (bytes.isEmpty()) return@runCatchingNonCancellation null
            val mime = detectImageMimeTypeOrNull(bytes) ?: return@runCatchingNonCancellation null
            val hash = "$ARTIST_COVER_PREFIX${fnv1a64Hex(bytes)}"
            coverCache.putIfAbsent(ExtractedArtwork(bytes = bytes, mimeType = mime, contentHash = hash))
        }.getOrNull()
    }

    private suspend fun readBoundedBytes(
        channel: ByteReadChannel,
        maxBytes: Int,
    ): ByteArray? {
        val chunks = mutableListOf<ByteArray>()
        val scratch = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = channel.readAvailable(scratch, 0, scratch.size)
            if (n < 0) break
            if (n == 0) continue
            if (total + n > maxBytes) return null
            chunks += scratch.copyOf(n)
            total += n
        }
        if (total == 0) return null
        val out = ByteArray(total)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(out, offset)
            offset += chunk.size
        }
        return out
    }

    private sealed interface DeezerLookupOutcome {
        data class Resolved(val imageUrl: String?) : DeezerLookupOutcome
        data object RateLimited : DeezerLookupOutcome
        data object Failed : DeezerLookupOutcome
    }

    private suspend fun queryDeezerArtistImageUrl(
        client: HttpClient,
        artistName: String,
    ): DeezerLookupOutcome {
        val encoded = artistName.trim().encodeURLQueryComponent()
        val url = "https://api.deezer.com/search/artist?q=$encoded&limit=8"
        var wasRateLimited = false
        val body = runCatchingNonCancellation {
            val response = client.get(url)
            if (response.status == HttpStatusCode.TooManyRequests) {
                wasRateLimited = true
                return@runCatchingNonCancellation null
            }
            if (!response.status.isSuccess()) return@runCatchingNonCancellation null
            response.bodyAsText()
        }.getOrNull()
        if (wasRateLimited) return DeezerLookupOutcome.RateLimited
        if (body == null) return DeezerLookupOutcome.Failed

        val parsed = runCatchingNonCancellation {
            DeezerJson.decodeFromString(DeezerArtistSearchResponse.serializer(), body)
        }.getOrNull() ?: return DeezerLookupOutcome.Failed

        // Deezer returns HTTP 200 with an `error` object (code 4 = quota limit); back off instead of negative-caching.
        if (parsed.error != null) return DeezerLookupOutcome.RateLimited

        val imageUrl = selectBestDeezerArtistImage(artistName, parsed.data)
        return DeezerLookupOutcome.Resolved(imageUrl = imageUrl)
    }

    @Serializable
    internal data class DeezerError(
        val type: String? = null,
        val message: String? = null,
        val code: Int? = null,
    )

    @Serializable
    internal data class DeezerArtistHit(
        val id: Long = 0L,
        val name: String = "",
        @SerialName("picture_xl")
        val pictureXl: String? = null,
        @SerialName("picture_big")
        val pictureBig: String? = null,
        @SerialName("picture_medium")
        val pictureMedium: String? = null,
        @SerialName("nb_fan")
        val fans: Long = 0L,
    )

    @Serializable
    internal data class DeezerArtistSearchResponse(
        val data: List<DeezerArtistHit> = emptyList(),
        val error: DeezerError? = null,
    )

    companion object {
        private const val ARTIST_COVER_PREFIX: String = "artist_"
        private const val REQUEST_PACING_MS: Long = 140L
        private const val ON_DEMAND_TIMEOUT_MS: Long = 2_500L
        private const val NOTIFY_BATCH_SIZE: Int = 16
        private const val MIN_NOTIFY_INTERVAL_MS: Long = 30_000L
        private const val MAX_PREFETCH_QUEUE_SIZE: Int = 200
        private const val MAX_CONSECUTIVE_QUOTA_ERRORS: Int = 3
        private const val QUOTA_BACKOFF_BASE_MS: Long = 5_000L
        private const val QUOTA_COOLDOWN_MS: Long = 5L * 60 * 1000
        private const val MAX_PORTRAIT_BYTES: Int = 2 * 1024 * 1024
        private const val NEGATIVE_CACHE_TTL_MS: Long = 7L * 24 * 60 * 60 * 1000
        private const val EMPTY_MD5_HASH: String = "d41d8cd98f00b204e9800998ecf8427e"

        private val DeezerJson = Json { ignoreUnknownKeys = true }
        private val SKIPPED_ARTIST_NAMES = OfflineMetadataNormalizer.PLACEHOLDER_ARTISTS + setOf(
            "various artists",
            "va",
            "soundtrack",
        )

        internal fun isSkippedArtistName(name: String): Boolean {
            val trimmed = name.trim()
            return trimmed.length < 2 || trimmed.lowercase() in SKIPPED_ARTIST_NAMES
        }

        internal fun isValidDeezerArtistImageUrl(url: String?): Boolean {
            val trimmed = url?.trim() ?: return false
            return (trimmed.startsWith("https://") || trimmed.startsWith("http://")) &&
                "/images/artist//" !in trimmed &&
                EMPTY_MD5_HASH !in trimmed &&
                !trimmed.endsWith("/image")
        }

        internal fun selectBestDeezerArtistImage(
            targetName: String,
            hits: List<DeezerArtistHit>,
        ): String? {
            if (hits.isEmpty()) return null
            val targetTrimmed = targetName.trim()
            val targetNorm = normalizeArtistMatchKey(targetTrimmed)
            if (targetNorm.isEmpty()) return null

            val exactMatches = hits
                .filter { it.name.trim().equals(targetTrimmed, ignoreCase = true) }
                .sortedByDescending { it.fans }
            for (hit in exactMatches) {
                val url = pickPortraitUrl(hit)
                if (url != null) return url
            }

            val normalizedMatches = hits
                .filter { normalizeArtistMatchKey(it.name) == targetNorm }
                .sortedByDescending { it.fans }
            for (hit in normalizedMatches) {
                val url = pickPortraitUrl(hit)
                if (url != null) return url
            }
            return null
        }

        private fun pickPortraitUrl(hit: DeezerArtistHit): String? {
            val candidates = listOf(hit.pictureBig, hit.pictureXl, hit.pictureMedium)
            return candidates.firstOrNull { isValidDeezerArtistImageUrl(it) }
        }

        internal fun normalizeArtistMatchKey(raw: String): String {
            val sb = StringBuilder(raw.length)
            var lastWasSpace = true
            for (ch in raw.lowercase().replace("&", " and ")) {
                if (ch.isLetterOrDigit()) {
                    sb.append(ch)
                    lastWasSpace = false
                } else if (!lastWasSpace && isMatchSeparator(ch)) {
                    sb.append(' ')
                    lastWasSpace = true
                }
            }
            return sb.toString().trim()
        }

        private fun isMatchSeparator(ch: Char): Boolean =
            ch.isWhitespace() || ch == '-' || ch == '_' || ch == '.'
    }
}
