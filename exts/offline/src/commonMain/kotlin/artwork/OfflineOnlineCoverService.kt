package dev.brahmkshatriya.echo.offline.artwork

import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.offline.CachedOnlineCover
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Lazily fetches missing album and track cover artwork from Apple's free global iTunes Search API
 * (no API key required) and caches both lookup metadata (in [OfflineDatabase]) and downloaded
 * image bytes (in [OfflineCoverCache]) so covers stay available offline without blocking playback
 * or feed rendering.
 */
class OfflineOnlineCoverService(
    private val database: OfflineDatabase,
    private val coverCache: OfflineCoverCache,
    private val httpClient: HttpClient?,
    private val isOnline: () -> Boolean = { true },
    private val isEnabled: () -> Boolean = { true },
) {
    private val cacheLock = Mutex()

    private var hydrated: Boolean = false
    private val memoryCache = HashMap<String, CachedOnlineCover>()
    private val pendingCoverKeys = HashSet<String>()
    private var consecutiveQuotaHits: Int = 0

    @Volatile
    private var rateLimitedUntilMs: Long = 0L

    sealed interface OnlineCoverLookupState {
        data class Cached(val source: ImageSource) : OnlineCoverLookupState
        data object Fetchable : OnlineCoverLookupState
        data object Unavailable : OnlineCoverLookupState
    }

    suspend fun ensureHydrated() {
        cacheLock.withLock {
            if (hydrated) return
            val all = runCatchingNonCancellation { database.loadAllOnlineCovers() }.getOrDefault(emptyMap())
            memoryCache.clear()
            memoryCache.putAll(all)
            hydrated = true
        }
    }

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

    suspend fun cachedCoverKeysFor(
        albumIds: Collection<String> = emptyList(),
        trackIds: Collection<String> = emptyList(),
    ): List<String> {
        if (!isEnabled() || httpClient == null || (albumIds.isEmpty() && trackIds.isEmpty())) return emptyList()
        ensureHydrated()
        return cacheLock.withLock {
            buildList {
                for (albumId in albumIds) {
                    memoryCache[albumTargetKey(albumId)]?.coverKey?.takeIf(String::isNotBlank)?.let(::add)
                }
                for (trackId in trackIds) {
                    memoryCache[trackTargetKey(trackId)]?.coverKey?.takeIf(String::isNotBlank)?.let(::add)
                }
            }
        }
    }

    suspend fun inspectAlbumCover(
        albumId: String,
        albumTitle: String,
        artistNames: List<String>,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): OnlineCoverLookupState {
        if (!isEnabled() || httpClient == null) return OnlineCoverLookupState.Unavailable
        val targetKey = albumTargetKey(albumId)
        val cached = checkLocalCacheState(targetKey, preparedCovers)
        if (cached != null) return cached
        if (!isOnline() || isRateLimitedNow() || isSkippedAlbumTitle(albumTitle)) {
            return OnlineCoverLookupState.Unavailable
        }
        val cleanArtists = filterValidArtistNames(artistNames)
        if (cleanArtists.isEmpty() && normalizeArtworkMatchKey(albumTitle).length < MIN_SOLO_ALBUM_TITLE_LEN) {
            return OnlineCoverLookupState.Unavailable
        }
        return OnlineCoverLookupState.Fetchable
    }

    suspend fun inspectTrackCover(
        trackId: String,
        trackTitle: String,
        artistNames: List<String>,
        albumTitle: String?,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): OnlineCoverLookupState {
        if (!isEnabled() || httpClient == null) return OnlineCoverLookupState.Unavailable
        val targetKey = trackTargetKey(trackId)
        val cached = checkLocalCacheState(targetKey, preparedCovers)
        if (cached != null) return cached
        if (!isOnline() || isRateLimitedNow() || isSkippedTrackTitle(trackTitle)) {
            return OnlineCoverLookupState.Unavailable
        }
        val cleanArtists = filterValidArtistNames(artistNames)
        val hasValidAlbum = albumTitle != null && !isSkippedAlbumTitle(albumTitle)
        if (cleanArtists.isEmpty() && !hasValidAlbum && normalizeArtworkMatchKey(trackTitle).length < MIN_SOLO_TRACK_TITLE_LEN) {
            return OnlineCoverLookupState.Unavailable
        }
        return OnlineCoverLookupState.Fetchable
    }

    suspend fun resolveOrFetchAlbumNow(
        albumId: String,
        albumTitle: String,
        artistNames: List<String>,
        singleTrackFallback: Pair<String, List<String>>? = null,
    ): ImageSource? {
        if (!isEnabled() || httpClient == null) return null
        val targetKey = albumTargetKey(albumId)
        when (val state = checkLocalCacheState(targetKey)) {
            is OnlineCoverLookupState.Cached -> return state.source
            OnlineCoverLookupState.Unavailable -> return null
            OnlineCoverLookupState.Fetchable, null -> Unit
        }
        if (!isOnline() || isRateLimitedNow() || isSkippedAlbumTitle(albumTitle)) return null
        val outcome = withTimeoutOrNull(ON_DEMAND_TIMEOUT_MS.milliseconds) {
            fetchAndCacheAlbum(targetKey, albumTitle, artistNames, singleTrackFallback)
        } ?: return null
        return finishFetchOutcome(outcome)
    }

    suspend fun resolveOrFetchTrackNow(
        trackId: String,
        trackTitle: String,
        artistNames: List<String>,
        albumTitle: String?,
    ): ImageSource? {
        if (!isEnabled() || httpClient == null) return null
        val targetKey = trackTargetKey(trackId)
        when (val state = checkLocalCacheState(targetKey)) {
            is OnlineCoverLookupState.Cached -> return state.source
            OnlineCoverLookupState.Unavailable -> return null
            OnlineCoverLookupState.Fetchable, null -> Unit
        }
        if (!isOnline() || isRateLimitedNow() || isSkippedTrackTitle(trackTitle)) return null
        val outcome = withTimeoutOrNull(ON_DEMAND_TIMEOUT_MS.milliseconds) {
            fetchAndCacheTrack(targetKey, trackTitle, artistNames, albumTitle)
        } ?: return null
        return finishFetchOutcome(outcome)
    }

    suspend fun clearCache() {
        consecutiveQuotaHits = 0
        rateLimitedUntilMs = 0L
        cacheLock.withLock {
            memoryCache.clear()
            hydrated = true
        }
        coverCache.deleteKeysWithPrefix(ONLINE_COVER_PREFIX)
        database.clearOnlineCovers()
    }

    private suspend fun checkLocalCacheState(
        targetKey: String,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): OnlineCoverLookupState? {
        ensureHydrated()
        val cached = cacheLock.withLock { memoryCache[targetKey] } ?: return null
        resolveCachedSource(cached, preparedCovers)?.let { return OnlineCoverLookupState.Cached(it) }
        val expired = (offlineNowMs() - cached.fetchedAtMs) >= NEGATIVE_CACHE_TTL_MS
        return if (expired) null else OnlineCoverLookupState.Unavailable
    }

    private suspend fun finishFetchOutcome(outcome: CoverFetchOutcome): ImageSource? {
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

    private fun isRateLimitedNow(): Boolean = offlineNowMs() < rateLimitedUntilMs

    private class CoverFetchOutcome(
        val entry: CachedOnlineCover? = null,
        val rateLimited: Boolean = false,
    )

    private suspend fun fetchAndCacheAlbum(
        targetKey: String,
        albumTitle: String,
        artistNames: List<String>,
        singleTrackFallback: Pair<String, List<String>>?,
    ): CoverFetchOutcome {
        val client = httpClient ?: return CoverFetchOutcome()
        val cleanArtists = filterValidArtistNames(artistNames)
        val primaryArtist = cleanArtists.firstOrNull()
        val query = buildSearchTerm(albumTitle, primaryArtist)
        val lookup = queryItunes(client, entity = "album", term = query)
        return when (lookup) {
            ItunesLookupOutcome.RateLimited -> CoverFetchOutcome(rateLimited = true)
            ItunesLookupOutcome.Failed -> CoverFetchOutcome()
            is ItunesLookupOutcome.Hits -> {
                var imageUrl = selectBestItunesAlbumArtwork(albumTitle, cleanArtists, lookup.results)
                if (imageUrl == null && singleTrackFallback != null) {
                    val [fallbackTitle, fallbackArtists] = singleTrackFallback
                    val trackLookup = queryItunesTrackFallback(client, fallbackTitle, fallbackArtists, albumTitle)
                    if (trackLookup is ItunesLookupOutcome.RateLimited) {
                        return CoverFetchOutcome(rateLimited = true)
                    }
                    if (trackLookup is ItunesLookupOutcome.Hits) {
                        imageUrl = selectBestItunesTrackArtwork(
                            trackTitle = fallbackTitle,
                            artistNames = filterValidArtistNames(fallbackArtists),
                            albumTitle = albumTitle,
                            hits = trackLookup.results,
                        )
                    }
                }
                persistResolvedCover(client, targetKey, imageUrl)
            }
        }
    }

    private suspend fun queryItunesTrackFallback(
        client: HttpClient,
        trackTitle: String,
        artistNames: List<String>,
        albumTitle: String?,
    ): ItunesLookupOutcome {
        if (isSkippedTrackTitle(trackTitle)) return ItunesLookupOutcome.Hits(emptyList())
        val primaryArtist = filterValidArtistNames(artistNames).firstOrNull()
        val fallbackTerm = buildSearchTerm(trackTitle, primaryArtist ?: albumTitle?.takeUnless(::isSkippedAlbumTitle))
        return queryItunes(client, entity = "song", term = fallbackTerm)
    }

    private suspend fun fetchAndCacheTrack(
        targetKey: String,
        trackTitle: String,
        artistNames: List<String>,
        albumTitle: String?,
    ): CoverFetchOutcome {
        val client = httpClient ?: return CoverFetchOutcome()
        val cleanArtists = filterValidArtistNames(artistNames)
        val qualifier = cleanArtists.firstOrNull() ?: albumTitle?.takeUnless(::isSkippedAlbumTitle)
        val query = buildSearchTerm(trackTitle, qualifier)
        return when (val lookup = queryItunes(client, entity = "song", term = query)) {
            ItunesLookupOutcome.RateLimited -> CoverFetchOutcome(rateLimited = true)
            ItunesLookupOutcome.Failed -> CoverFetchOutcome()
            is ItunesLookupOutcome.Hits -> {
                val imageUrl = selectBestItunesTrackArtwork(trackTitle, cleanArtists, albumTitle, lookup.results)
                persistResolvedCover(client, targetKey, imageUrl)
            }
        }
    }

    private suspend fun persistResolvedCover(
        client: HttpClient,
        targetKey: String,
        imageUrl: String?,
    ): CoverFetchOutcome {
        val now = offlineNowMs()
        val coverKey = if (imageUrl != null) {
            downloadAndCacheOnlineImage(
                client = client,
                imageUrl = imageUrl,
                coverPrefix = ONLINE_COVER_PREFIX,
                maxBytes = MAX_COVER_BYTES,
                coverCache = coverCache,
                onReserveKey = { key -> cacheLock.withLock { pendingCoverKeys += key } },
                onReleaseUnusedKey = { key -> cacheLock.withLock { pendingCoverKeys.remove(key) } },
            )
        } else {
            null
        }
        return try {
            val entry = CachedOnlineCover(
                targetKey = targetKey,
                imageUrl = imageUrl,
                coverKey = coverKey,
                fetchedAtMs = now,
            )
            cacheLock.withLock { memoryCache[targetKey] = entry }
            runCatchingNonCancellation { database.upsertOnlineCover(entry) }
            CoverFetchOutcome(entry = entry)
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
        entry: CachedOnlineCover,
        preparedCovers: OfflineCoverCache.PreparedCovers? = null,
    ): ImageSource? {
        val key = entry.coverKey
        if (key != null) {
            coverCache.resolveImageSource(key, preparedCovers)?.let { return it }
        }
        val url = entry.imageUrl?.takeIf(::isValidArtworkUrl) ?: return null
        return ImageSource.Url(url)
    }

    private sealed interface ItunesLookupOutcome {
        data class Hits(val results: List<ItunesSearchHit>) : ItunesLookupOutcome
        data object RateLimited : ItunesLookupOutcome
        data object Failed : ItunesLookupOutcome
    }

    private suspend fun queryItunes(
        client: HttpClient,
        entity: String,
        term: String,
    ): ItunesLookupOutcome {
        val encoded = term.trim().encodeURLQueryComponent()
        val url = "https://itunes.apple.com/search?media=music&entity=$entity&limit=8&term=$encoded"
        var wasRateLimited = false
        val body = runCatchingNonCancellation {
            val response = client.get(url)
            if (response.status == HttpStatusCode.TooManyRequests || response.status == HttpStatusCode.Forbidden) {
                wasRateLimited = true
                return@runCatchingNonCancellation null
            }
            if (!response.status.isSuccess()) return@runCatchingNonCancellation null
            response.bodyAsText()
        }.getOrNull()
        if (wasRateLimited) return ItunesLookupOutcome.RateLimited
        if (body == null) return ItunesLookupOutcome.Failed
        val parsed = runCatchingNonCancellation {
            ItunesJson.decodeFromString(ItunesSearchResponse.serializer(), body)
        }.getOrNull() ?: return ItunesLookupOutcome.Failed
        return ItunesLookupOutcome.Hits(parsed.results)
    }

    @Serializable
    internal class ItunesSearchHit(
        val artistName: String? = null,
        val collectionArtistName: String? = null,
        val collectionName: String? = null,
        val trackName: String? = null,
        val artworkUrl100: String? = null,
        val artworkUrl60: String? = null,
    )

    @Serializable
    internal class ItunesSearchResponse(
        val resultCount: Int = 0,
        val results: List<ItunesSearchHit> = emptyList(),
    )

    companion object {
        private const val ONLINE_COVER_PREFIX: String = "online_cover_"
        private const val ON_DEMAND_TIMEOUT_MS: Long = 4_000L
        private const val MAX_CONSECUTIVE_QUOTA_ERRORS: Int = 3
        private const val QUOTA_COOLDOWN_MS: Long = 5L * 60 * 1000
        private const val MAX_COVER_BYTES: Int = 2 * 1024 * 1024
        private const val NEGATIVE_CACHE_TTL_MS: Long = 7L * 24 * 60 * 60 * 1000
        private const val MIN_SOLO_ALBUM_TITLE_LEN: Int = 3
        private const val MIN_SOLO_TRACK_TITLE_LEN: Int = 5

        private val ItunesJson = Json { ignoreUnknownKeys = true }
        private val ITUNES_SIZE_SUFFIX_REGEX = Regex("""/\d+x\d+bb(?:-\d+)?\.(jpg|jpeg|png|webp)$""", RegexOption.IGNORE_CASE)
        private val GENERIC_TRACK_TITLE_REGEX = Regex(
            """^(?:track|audio|recording|record|voice|rec|aud|ptt|whatsapp\s+audio|song|untitled|memo|clip)[\s._-]*\d+$|^\d+$""",
            RegexOption.IGNORE_CASE,
        )
        private val SKIPPED_ALBUM_TITLES = setOf(
            "<unknown>",
            "unknown album",
            "unknown",
            "n/a",
            "none",
            "single",
            "singles",
            "music",
            "my music",
            "downloads",
            "download",
            "audio",
            "songs",
            "telegram",
            "telegram audio",
            "whatsapp",
            "whatsapp audio",
            "recordings",
            "voice recorder",
            "misc",
            "other",
            "various",
            "untitled",
            "new folder",
            "internal storage",
            "sd card",
            "ringtones",
            "notifications",
            "podcasts",
        )
        private val SKIPPED_TRACK_TITLES = setOf(
            "<unknown>",
            "unknown",
            "unknown track",
            "untitled",
            "track",
            "audio",
            "recording",
            "n/a",
            "none",
        )

        internal fun albumTargetKey(albumId: String): String = "album:$albumId"

        internal fun trackTargetKey(trackId: String): String = "track:$trackId"

        internal fun isSkippedAlbumTitle(title: String): Boolean {
            val trimmed = title.trim()
            return trimmed.length < 2 || trimmed.lowercase() in SKIPPED_ALBUM_TITLES
        }

        internal fun isSkippedTrackTitle(title: String): Boolean {
            val trimmed = title.trim()
            val lower = trimmed.lowercase()
            return trimmed.length < 2 || lower in SKIPPED_TRACK_TITLES || GENERIC_TRACK_TITLE_REGEX.matches(trimmed)
        }

        internal fun filterValidArtistNames(artistNames: List<String>): List<String> =
            artistNames.map(String::trim)
                .filter { it.isNotEmpty() && !OfflineArtistImageService.isSkippedArtistName(it) }
                .distinct()

        internal fun isValidArtworkUrl(url: String?): Boolean {
            val trimmed = url?.trim() ?: return false
            return trimmed.startsWith("https://") || trimmed.startsWith("http://")
        }

        internal fun upgradeItunesArtworkUrl(raw: String?): String? {
            val trimmed = raw?.trim()?.takeIf(::isValidArtworkUrl) ?: return null
            return ITUNES_SIZE_SUFFIX_REGEX.replace(trimmed, "/600x600bb.$1")
        }

        internal fun selectBestItunesAlbumArtwork(
            albumTitle: String,
            artistNames: List<String>,
            hits: List<ItunesSearchHit>,
        ): String? {
            if (hits.isEmpty()) return null
            val targetNorm = normalizeArtworkMatchKey(albumTitle)
            val targetBase = normalizeArtworkMatchKey(stripArtworkEditionSuffixes(albumTitle))
            if (targetNorm.isEmpty()) return null
            val localArtistKeys = artistNames.map(::normalizeArtworkMatchKey).filter(String::isNotEmpty)

            var bestUrl: String? = null
            var bestScore = 0
            for (hit in hits) {
                val url = upgradeItunesArtworkUrl(hit.artworkUrl100 ?: hit.artworkUrl60) ?: continue
                val score = scoreAlbumHit(targetNorm, targetBase, localArtistKeys, hit)
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = url
                }
            }
            return bestUrl
        }

        internal fun selectBestItunesTrackArtwork(
            trackTitle: String,
            artistNames: List<String>,
            albumTitle: String?,
            hits: List<ItunesSearchHit>,
        ): String? {
            if (hits.isEmpty()) return null
            val targetNorm = normalizeArtworkMatchKey(trackTitle)
            val targetBase = normalizeArtworkMatchKey(stripArtworkEditionSuffixes(trackTitle))
            if (targetNorm.isEmpty()) return null
            val localArtistKeys = artistNames.map(::normalizeArtworkMatchKey).filter(String::isNotEmpty)
            val validAlbum = albumTitle?.takeUnless(::isSkippedAlbumTitle)
            val albumNorm = validAlbum?.let(::normalizeArtworkMatchKey)?.takeIf(String::isNotEmpty)
            val albumBase = validAlbum?.let { normalizeArtworkMatchKey(stripArtworkEditionSuffixes(it)) }?.takeIf(String::isNotEmpty)

            var bestUrl: String? = null
            var bestScore = 0
            for (hit in hits) {
                val url = upgradeItunesArtworkUrl(hit.artworkUrl100 ?: hit.artworkUrl60) ?: continue
                val score = scoreTrackHit(targetNorm, targetBase, localArtistKeys, albumNorm, albumBase, hit)
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = url
                }
            }
            return bestUrl
        }

        private fun scoreAlbumHit(
            targetNorm: String,
            targetBase: String,
            localArtistKeys: List<String>,
            hit: ItunesSearchHit,
        ): Int {
            val hitTitle = hit.collectionName ?: return 0
            val hitNorm = normalizeArtworkMatchKey(hitTitle)
            val hitBase = normalizeArtworkMatchKey(stripArtworkEditionSuffixes(hitTitle))
            val titleScore = when {
                hitNorm == targetNorm -> 100
                hitBase == targetBase && targetBase.length >= 2 -> 80
                else -> return 0
            }
            if (localArtistKeys.isEmpty()) {
                return if (titleScore == 100 && targetNorm.length >= MIN_SOLO_ALBUM_TITLE_LEN) {
                    titleScore
                } else if (targetBase.length >= 5) {
                    titleScore - 10
                } else {
                    0
                }
            }
            return if (matchesAnyArtist(localArtistKeys, hit.artistName, hit.collectionArtistName)) {
                titleScore + 50
            } else {
                0
            }
        }

        private fun scoreTrackHit(
            targetNorm: String,
            targetBase: String,
            localArtistKeys: List<String>,
            albumNorm: String?,
            albumBase: String?,
            hit: ItunesSearchHit,
        ): Int {
            val hitTitle = hit.trackName ?: return 0
            val hitNorm = normalizeArtworkMatchKey(hitTitle)
            val hitBase = normalizeArtworkMatchKey(stripArtworkEditionSuffixes(hitTitle))
            val titleScore = when {
                hitNorm == targetNorm -> 100
                hitBase == targetBase && targetBase.length >= 2 -> 80
                else -> return 0
            }
            val albumMatches = matchesAlbumTitle(albumNorm, albumBase, hit.collectionName)
            if (localArtistKeys.isEmpty()) {
                if (albumMatches) return titleScore + 30
                return if (titleScore == 100 && targetNorm.length >= MIN_SOLO_TRACK_TITLE_LEN) titleScore else 0
            }
            if (!matchesAnyArtist(localArtistKeys, hit.artistName, hit.collectionArtistName)) return 0
            return titleScore + 50 + if (albumMatches) 25 else 0
        }

        private fun matchesAlbumTitle(
            albumNorm: String?,
            albumBase: String?,
            remoteCollection: String?,
        ): Boolean {
            if (albumNorm == null || remoteCollection == null) return false
            val hitNorm = normalizeArtworkMatchKey(remoteCollection)
            if (hitNorm == albumNorm) return true
            val hitBase = normalizeArtworkMatchKey(stripArtworkEditionSuffixes(remoteCollection))
            return albumBase != null && hitBase == albumBase
        }

        private fun matchesAnyArtist(
            localArtistKeys: List<String>,
            remoteArtist: String?,
            remoteCollectionArtist: String?,
        ): Boolean {
            val remoteKeys = listOfNotNull(remoteArtist, remoteCollectionArtist)
                .map(::normalizeArtworkMatchKey)
                .filter(String::isNotEmpty)
            if (remoteKeys.isEmpty()) return false
            for (local in localArtistKeys) {
                for (remote in remoteKeys) {
                    if (local == remote) return true
                    if (local.length >= 3 && containsNormalizedPhrase(remote, local)) return true
                    if (remote.length >= 4 && containsNormalizedPhrase(local, remote)) return true
                }
            }
            return false
        }

        private fun buildSearchTerm(primary: String, secondary: String?): String {
            val cleanPrimary = stripArtworkEditionSuffixes(primary).trim().ifEmpty { primary.trim() }
            val cleanSecondary = secondary?.trim()?.takeIf(String::isNotEmpty)
            return if (cleanSecondary != null) "$cleanPrimary $cleanSecondary" else cleanPrimary
        }
    }
}
