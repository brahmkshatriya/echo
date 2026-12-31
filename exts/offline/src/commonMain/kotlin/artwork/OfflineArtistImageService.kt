package dev.brahmkshatriya.echo.offline.artwork

import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.offline.CachedArtistImage
import dev.brahmkshatriya.echo.offline.scanner.OfflineMetadataNormalizer
import dev.brahmkshatriya.echo.offline.storage.OfflineCoverCache
import dev.brahmkshatriya.echo.offline.storage.OfflineDatabase
import dev.brahmkshatriya.echo.offline.storage.offlineNowMs
import dev.brahmkshatriya.echo.runCatchingNonCancellation
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLQueryComponent
import io.ktor.http.isSuccess
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.NonCancellable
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
) {
    private val cacheLock = Mutex()

    private var hydrated: Boolean = false
    private val memoryCache = HashMap<String, CachedArtistImage>()
    private val pendingCoverKeys = HashSet<String>()
    private var consecutiveQuotaHits: Int = 0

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
     * Returns all persisted and currently in-flight artist portrait cover keys so cover-cache
     * orphan pruning never races with freshly written artist covers.
     */
    suspend fun snapshotActiveCoverKeys(): Set<String> {
        ensureHydrated()
        return cacheLock.withLock {
            buildSet(memoryCache.size + pendingCoverKeys.size) {
                for (entry in memoryCache.values) {
                    entry.coverKey?.let(::add)
                }
                addAll(pendingCoverKeys)
            }
        }
    }

    /** Result of inspecting the local artist portrait cache without performing network I/O. */
    sealed interface ArtistPortraitLookupState {
        data class Cached(val source: ImageSource) : ArtistPortraitLookupState
        data object Fetchable : ArtistPortraitLookupState
        data object Unavailable : ArtistPortraitLookupState
    }

    suspend fun cachedCoverKeysFor(artistIds: Collection<String>): List<String> {
        if (!isEnabled() || httpClient == null || artistIds.isEmpty()) return emptyList()
        ensureHydrated()
        return cacheLock.withLock {
            buildList {
                for (artistId in artistIds) {
                    memoryCache[artistId]?.coverKey?.takeIf(String::isNotBlank)?.let(::add)
                }
            }
        }
    }

    /**
     * Checks local memory/SQLite cache for an artist portrait without blocking on network I/O.
     * Returns [ArtistPortraitLookupState.Fetchable] when the portrait is uncached and eligible
     * for lazy resolution via `ImageSource.Custom`.
     */
    suspend fun inspectPortrait(
        artistId: String,
        artistName: String,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): ArtistPortraitLookupState {
        if (!isEnabled() || httpClient == null) return ArtistPortraitLookupState.Unavailable
        ensureHydrated()
        val cached = cacheLock.withLock { memoryCache[artistId] }
        if (cached != null) {
            resolveCachedSource(cached, preparedCovers)?.let { return ArtistPortraitLookupState.Cached(it) }
            val expired = (offlineNowMs() - cached.fetchedAtMs) >= NEGATIVE_CACHE_TTL_MS
            if (!expired) return ArtistPortraitLookupState.Unavailable
        }
        if (!isOnline() || isSkippedArtistName(artistName) || isRateLimitedNow()) {
            return ArtistPortraitLookupState.Unavailable
        }
        return ArtistPortraitLookupState.Fetchable
    }

    /**
     * Resolves a cached artist portrait, or attempts a bounded on-demand lookup when lazily
     * requested via `images { load { ... } }`.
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
        if (outcome.rateLimited) {
            consecutiveQuotaHits++
            if (consecutiveQuotaHits >= MAX_CONSECUTIVE_QUOTA_ERRORS) {
                rateLimitedUntilMs = offlineNowMs() + QUOTA_COOLDOWN_MS
            }
            return null
        }
        consecutiveQuotaHits = 0
        return outcome.entry?.let { resolveCachedSource(it) }
    }

    suspend fun clearCache() {
        consecutiveQuotaHits = 0
        rateLimitedUntilMs = 0L
        cacheLock.withLock {
            memoryCache.clear()
            hydrated = true
        }
        coverCache.deleteKeysWithPrefix(ARTIST_COVER_PREFIX)
        database.clearArtistImages()
    }

    private fun isRateLimitedNow(): Boolean = offlineNowMs() < rateLimitedUntilMs

    private class ArtistFetchOutcome(
        val entry: CachedArtistImage? = null,
        val rateLimited: Boolean = false,
    )

    private suspend fun fetchAndCacheArtist(artistId: String, artistName: String): ArtistFetchOutcome {
        val client = httpClient ?: return ArtistFetchOutcome()
        return when (val lookup = queryDeezerArtistImageUrl(client, artistName)) {
            DeezerLookupOutcome.RateLimited -> ArtistFetchOutcome(rateLimited = true)
            DeezerLookupOutcome.Failed -> ArtistFetchOutcome()
            is DeezerLookupOutcome.Resolved -> persistResolvedArtistPortrait(client, artistId, artistName, lookup.imageUrl)
        }
    }

    private suspend fun persistResolvedArtistPortrait(
        client: HttpClient,
        artistId: String,
        artistName: String,
        imageUrl: String?,
    ): ArtistFetchOutcome {
        val now = offlineNowMs()
        val coverKey = if (imageUrl != null) downloadAndCachePortrait(client, imageUrl) else null
        return try {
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
        } finally {
            releasePendingCoverKey(coverKey)
        }
    }

    private suspend fun releasePendingCoverKey(coverKey: String?) {
        if (coverKey == null) return
        withContext(NonCancellable) {
            cacheLock.withLock { pendingCoverKeys.remove(coverKey) }
        }
    }

    private suspend fun resolveCachedSource(
        entry: CachedArtistImage,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): ImageSource? {
        val key = entry.coverKey
        if (key != null) {
            coverCache.resolveImageSource(key, preparedCovers)?.let { return it }
        }
        val url = entry.imageUrl?.takeIf { isValidDeezerArtistImageUrl(it) } ?: return null
        return ImageSource.Url(url)
    }

    private suspend fun downloadAndCachePortrait(client: HttpClient, imageUrl: String): String? =
        downloadAndCacheOnlineImage(
            client = client,
            imageUrl = imageUrl,
            coverPrefix = ARTIST_COVER_PREFIX,
            maxBytes = MAX_PORTRAIT_BYTES,
            coverCache = coverCache,
            onReserveKey = { key -> cacheLock.withLock { pendingCoverKeys += key } },
            onReleaseUnusedKey = { key -> cacheLock.withLock { pendingCoverKeys.remove(key) } },
        )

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
    internal class DeezerError(
        val type: String? = null,
        val message: String? = null,
        val code: Int? = null,
    )

    @Serializable
    internal class DeezerArtistHit(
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
    internal class DeezerArtistSearchResponse(
        val data: List<DeezerArtistHit> = emptyList(),
        val error: DeezerError? = null,
    )

    companion object {
        private const val ARTIST_COVER_PREFIX: String = "artist_"
        private const val ON_DEMAND_TIMEOUT_MS: Long = 2_500L
        private const val MAX_CONSECUTIVE_QUOTA_ERRORS: Int = 3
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

        internal fun normalizeArtistMatchKey(raw: String): String = normalizeArtworkMatchKey(raw)
    }
}
