package dev.brahmkshatriya.echo.testing

import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoFiles
import dev.brahmkshatriya.echo.dsl.EchoNativeDriver
import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.InMemoryEchoAccounts
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EchoFileRoot
import dev.brahmkshatriya.echo.models.EchoFileScanChunk
import dev.brahmkshatriya.echo.models.EchoFileSliceResult
import dev.brahmkshatriya.echo.models.EchoFilesCapabilities
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.PlayerBackground
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.sandbox.EchoCrossExtensionGuard
import dev.brahmkshatriya.echo.sandbox.SandboxInMemoryEchoStorage

/**
 * Outgoing HTTP or WebSocket request captured by [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime] and passed to
 * [EchoTestConfig.http][dev.brahmkshatriya.echo.testing.EchoTestConfig.http] and [EchoTestConfig.httpInterceptor][dev.brahmkshatriya.echo.testing.EchoTestConfig.httpInterceptor].
 *
 * @property method HTTP method string (e.g., `"GET"`, `"POST"`).
 * @property url Full target URL.
 * @property headers Effective request headers.
 * @property body Raw request body bytes.
 * @property contentType Optional request `Content-Type` header value.
 */
public data class EchoTestHttpRequest(
    public val method: String = "GET",
    public val url: String,
    public val headers: Map<String, String> = emptyMap(),
    public val body: ByteArray = ByteArray(0),
    public val contentType: String? = null,
) {
    /** Decodes [body][dev.brahmkshatriya.echo.testing.EchoTestHttpRequest.body] as UTF-8 text. */
    public fun bodyAsText(): String = body.decodeToString()

    /** Looks up the value for header [name] using case-insensitive matching. */
    public fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is EchoTestHttpRequest &&
                method == other.method &&
                url == other.url &&
                headers == other.headers &&
                body.contentEquals(other.body) &&
                contentType == other.contentType
            )

    override fun hashCode(): Int {
        var result = method.hashCode()
        result = 31 * result + url.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + body.contentHashCode()
        result = 31 * result + contentType.hashCode()
        return result
    }
}

/**
 * Stubbed or intercepted HTTP response returned by [EchoTestConfig.http][dev.brahmkshatriya.echo.testing.EchoTestConfig.http] or
 * [EchoTestConfig.httpInterceptor][dev.brahmkshatriya.echo.testing.EchoTestConfig.httpInterceptor].
 *
 * @property statusCode HTTP status code (e.g., `200`, `401`, `404`).
 * @property headers Response headers preserving multi-value lists per header name.
 * @property body Raw response body bytes.
 */
public data class EchoTestHttpResponse(
    public val statusCode: Int,
    public val headers: Map<String, List<String>> = emptyMap(),
    public val body: ByteArray = ByteArray(0),
) {
    /** `true` when [statusCode][dev.brahmkshatriya.echo.testing.EchoTestHttpResponse.statusCode] is in `200..299`. */
    public val isSuccessful: Boolean
        get() = statusCode in 200..299

    /** Decodes [body][dev.brahmkshatriya.echo.testing.EchoTestHttpResponse.body] as UTF-8 text. */
    public fun bodyAsText(): String = body.decodeToString()

    /** Looks up the first value for header [name] using case-insensitive matching. */
    public fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is EchoTestHttpResponse &&
                statusCode == other.statusCode &&
                headers == other.headers &&
                body.contentEquals(other.body)
            )

    override fun hashCode(): Int {
        var result = statusCode
        result = 31 * result + headers.hashCode()
        result = 31 * result + body.contentHashCode()
        return result
    }
}

/**
 * Severity level of a log entry captured by [EchoTestRuntime.logs][dev.brahmkshatriya.echo.testing.EchoTestRuntime.logs].
 */
public enum class EchoTestLogLevel {
    Debug,
    Info,
    Warn,
    Error,
}

/**
 * Single log entry recorded through [dev.brahmkshatriya.echo.dsl.EchoLogger] during a test run.
 *
 * @property level Log severity level.
 * @property message Log message text.
 * @property cause Optional diagnostic cause passed to `log.error(...)`.
 */
public data class EchoTestLog(
    public val level: EchoTestLogLevel,
    public val message: String,
    public val cause: String? = null,
)

/**
 * User-visible notification captured through [dev.brahmkshatriya.echo.dsl.EchoMessages] during a test run.
 *
 * @property text Notification text shown to the user.
 * @property actionLabel Optional action button label.
 * @property onAction Optional action callback captured for test invocation.
 */
public data class EchoTestMessage(
    public val text: String,
    public val actionLabel: String? = null,
    public val onAction: (suspend () -> Unit)? = null,
)

/**
 * Working in-memory [EchoStorage] used by [EchoTestRuntime].
 *
 * Enforces the same POSIX path normalization and path-traversal checks as Echo's host storage and
 * provides in-memory [EchoDatabase][dev.brahmkshatriya.echo.dsl.EchoDatabase] instances via
 * [InMemoryEchoDatabase][dev.brahmkshatriya.echo.dsl.InMemoryEchoDatabase].
 */
public class EchoTestStorage internal constructor(
    checkAllowed: () -> Unit = {},
) : SandboxInMemoryEchoStorage(checkAllowed) {
    internal fun seedBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) {
        seedBytesInternal(area, path, bytes)
    }
}

internal class EchoTestNativeDriverGuard(
    private val extensionId: String,
    private val permissions: EchoExtensionPermissions?,
    private val delegate: EchoNativeDriver,
) : EchoNativeDriver {
    override val isAvailable: Boolean
        get() = (permissions == null || permissions.nativeDriver) && delegate.isAvailable

    override val platformKey: String?
        get() = if (permissions == null || permissions.nativeDriver) delegate.platformKey else null

    override suspend fun call(method: String, payload: ByteArray): ByteArray {
        if (permissions != null) {
            EchoTestPermissions.checkNativeDriver(extensionId, permissions)
        }
        return delegate.call(method, payload)
    }

    override suspend fun close() {
        if (permissions == null || permissions.nativeDriver) {
            delegate.close()
        }
    }
}

internal class EchoTestFilesGuard(
    private val extensionId: String,
    private val permissions: EchoExtensionPermissions?,
    private val delegate: EchoFiles,
) : EchoFiles {
    private fun requireAllowed() {
        if (permissions != null) {
            EchoTestPermissions.checkFiles(extensionId, permissions)
        }
    }

    override suspend fun capabilities(): EchoFilesCapabilities {
        if (permissions != null && !permissions.files) {
            return EchoFilesCapabilities(available = false)
        }
        return delegate.capabilities()
    }

    override suspend fun pickFolder(title: String?, initialPath: String?): EchoFileRoot? {
        requireAllowed()
        return delegate.pickFolder(title, initialPath)
    }

    override suspend fun suggestedMusicFolders(): List<EchoFileRoot> {
        requireAllowed()
        return delegate.suggestedMusicFolders()
    }

    override suspend fun addFolderPath(path: String): EchoFileRoot? {
        requireAllowed()
        return delegate.addFolderPath(path)
    }

    override suspend fun hasReadAccess(root: EchoFileRoot): Boolean {
        requireAllowed()
        return delegate.hasReadAccess(root)
    }

    override suspend fun releaseRoot(root: EchoFileRoot) {
        requireAllowed()
        delegate.releaseRoot(root)
    }

    override suspend fun startScan(
        root: EchoFileRoot,
        audioExtensions: Set<String>,
        coverFileNames: Set<String>,
        lyricExtensions: Set<String>,
        ignoreNomedia: Boolean,
    ): String {
        requireAllowed()
        return delegate.startScan(root, audioExtensions, coverFileNames, lyricExtensions, ignoreNomedia)
    }

    override suspend fun pollScanChunk(sessionId: String, maxEntries: Int): EchoFileScanChunk {
        requireAllowed()
        return delegate.pollScanChunk(sessionId, maxEntries)
    }

    override suspend fun finishScan(sessionId: String) {
        requireAllowed()
        delegate.finishScan(sessionId)
    }

    override suspend fun readHeaderAndTail(
        rootId: String,
        relativePath: String,
        playUri: String,
        headBytes: Int,
        tailBytes: Int,
        parseOggGranule: Boolean,
    ): EchoFileSliceResult {
        requireAllowed()
        return delegate.readHeaderAndTail(rootId, relativePath, playUri, headBytes, tailBytes, parseOggGranule)
    }

    override suspend fun readRange(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
    ): ByteArray {
        requireAllowed()
        return delegate.readRange(rootId, relativePath, playUri, offset, length)
    }

    override suspend fun readTextFile(
        rootId: String,
        relativePath: String,
        playUri: String,
        maxBytes: Int,
    ): String? {
        requireAllowed()
        return delegate.readTextFile(rootId, relativePath, playUri, maxBytes)
    }

    override suspend fun extractToCache(
        rootId: String,
        relativePath: String,
        playUri: String,
        offset: Long,
        length: Int,
        cacheSubdir: String,
        mimeTypeHint: String?,
    ): String? {
        requireAllowed()
        return delegate.extractToCache(rootId, relativePath, playUri, offset, length, cacheSubdir, mimeTypeHint)
    }

    override suspend fun resolveCachedImage(cacheSubdir: String, key: String): ImageSource? {
        requireAllowed()
        return delegate.resolveCachedImage(cacheSubdir, key)
    }

    override suspend fun resolveFolderCoverSource(rootId: String, playUri: String): ImageSource? {
        requireAllowed()
        return delegate.resolveFolderCoverSource(rootId, playUri)
    }

    override suspend fun setWatchedRoots(roots: List<EchoFileRoot>) {
        requireAllowed()
        delegate.setWatchedRoots(roots)
    }

    override suspend fun pollWatchChanges(): Boolean {
        requireAllowed()
        return delegate.pollWatchChanges()
    }
}

/**
 * Working in-memory [dev.brahmkshatriya.echo.dsl.EchoAccounts] store used by
 * [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime].
 *
 * Persists accounts and per-account secrets in memory and dispatches `auth { onAccountChanged }`
 * callbacks whenever the active account changes via
 * [select][dev.brahmkshatriya.echo.dsl.EchoAccounts.select],
 * [upsert][dev.brahmkshatriya.echo.dsl.EchoAccounts.upsert],
 * [signOut][dev.brahmkshatriya.echo.dsl.EchoAccounts.signOut], or
 * [applyAuthResult][dev.brahmkshatriya.echo.dsl.InMemoryEchoAccounts.applyAuthResult].
 */
public class EchoTestAccounts internal constructor(
    onActiveAccountChanged: suspend (Account?, Map<String, String>) -> Unit,
    onReauthRequested: (suspend (accountId: String?, message: String?) -> Unit)? = null,
) : InMemoryEchoAccounts(onActiveAccountChanged, onReauthRequested)

internal class EchoTestExtensions(
    private val callerId: String,
    private val permissions: EchoExtensionPermissions?,
    private val siblings: Map<String, EchoRuntimeInstance>,
) : EchoExtensions {
    private fun visibleSiblings(): List<EchoRuntimeInstance> {
        if (permissions != null && !permissions.extensions.enabled) return emptyList()
        val allowIds = permissions?.extensions?.ids.orEmpty()
        return siblings.values.filter { ext ->
            ext.info.id != callerId && (allowIds.isEmpty() || ext.info.id in allowIds)
        }
    }

    private fun EchoRuntimeInstance.toRemoteInfo(): RemoteExtensionInfo =
        RemoteExtensionInfo(
            id = info.id,
            packageId = info.packageId,
            name = info.name,
            version = info.version,
            capabilities = capabilities,
        )

    override suspend fun list(): List<RemoteExtensionInfo> =
        visibleSiblings().map { it.toRemoteInfo() }

    override suspend fun listWith(capability: Capability): List<RemoteExtensionInfo> =
        visibleSiblings().filter { capability in it.capabilities }.map { it.toRemoteInfo() }

    override suspend fun get(id: String): RemoteExtension? {
        if (id == callerId) return null
        if (permissions != null) {
            val extPerm = permissions.extensions
            if (!extPerm.enabled) return null
            if (extPerm.ids.isNotEmpty() && id !in extPerm.ids) return null
        }
        val target = siblings[id] ?: return null
        return TestRemoteExtensionAdapter(callerId, target, target.toRemoteInfo())
    }
}

private class TestRemoteExtensionAdapter(
    private val callerId: String,
    private val target: EchoRuntimeInstance,
    override val info: RemoteExtensionInfo,
) : RemoteExtension {
    override val capabilities: Set<Capability> get() = target.capabilities

    private suspend inline fun <T> guarded(crossinline block: suspend () -> T): T =
        EchoCrossExtensionGuard.withCrossExtensionHop(callerId, target.info.id) { block() }

    override suspend fun homeTabs(): List<Tab> =
        guarded { target.homeTabs() }

    override suspend fun homePage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        guarded { target.homePage(tab, cursor) }

    override suspend fun libraryTabs(): List<Tab> =
        guarded { target.libraryTabs() }

    override suspend fun libraryPage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        guarded { target.libraryPage(tab, cursor) }

    override suspend fun searchTabs(query: String): List<Tab> =
        guarded { target.searchTabs(query) }

    override suspend fun search(query: String, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        guarded { target.searchResults(query, tab, cursor) }

    override suspend fun quickSearch(query: String): List<QuickSearchItem> =
        guarded { target.quickSearch(query) }

    override suspend fun loadFeedTabs(ref: FeedRef): List<Tab> =
        guarded { target.loadFeedTabs(ref) }

    override suspend fun loadFeed(ref: FeedRef, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        guarded { target.loadFeed(ref, tab, cursor) }

    override suspend fun loadTrack(track: Track): Track =
        guarded { target.loadTrack(track) }

    override suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia =
        guarded { target.resolveStream(track, streamable) }

    override suspend fun loadTrackChapters(track: Track): List<Chapter> =
        guarded { target.loadTrackChapters(track) }

    override suspend fun loadTrackFeedTabs(track: Track): List<Tab> =
        guarded { target.loadTrackFeedTabs(track) }

    override suspend fun loadTrackFeed(track: Track, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        guarded { target.loadTrackFeed(track, tab, cursor) }

    override suspend fun loadAlbum(album: Album): Album =
        guarded { target.loadAlbum(album) }

    override suspend fun loadAlbumTracks(album: Album, cursor: String?): FeedPage<Track> =
        guarded { target.loadAlbumTracks(album, cursor) }

    override suspend fun loadAlbumFeedTabs(album: Album): List<Tab> =
        guarded { target.loadAlbumFeedTabs(album) }

    override suspend fun loadAlbumFeed(album: Album, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        guarded { target.loadAlbumFeed(album, tab, cursor) }

    override suspend fun loadArtist(artist: Artist): Artist =
        guarded { target.loadArtist(artist) }

    override suspend fun loadArtistFeedTabs(artist: Artist): List<Tab> =
        guarded { target.loadArtistFeedTabs(artist) }

    override suspend fun loadArtistFeed(artist: Artist, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        guarded { target.loadArtistFeed(artist, tab, cursor) }

    override suspend fun loadPlaylist(playlist: Playlist): Playlist =
        guarded { target.loadPlaylist(playlist) }

    override suspend fun loadPlaylistTracks(playlist: Playlist, cursor: String?): FeedPage<Track> =
        guarded { target.loadPlaylistTracks(playlist, cursor) }

    override suspend fun loadPlaylistFeedTabs(playlist: Playlist): List<Tab> =
        guarded { target.loadPlaylistFeedTabs(playlist) }

    override suspend fun loadPlaylistFeed(playlist: Playlist, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        guarded { target.loadPlaylistFeed(playlist, tab, cursor) }

    override suspend fun radioFrom(item: Actionable, context: Actionable?): Radio =
        guarded { target.radioFrom(item, context) }

    override suspend fun loadRadioTracks(radio: Radio, cursor: String?): FeedPage<Track> =
        guarded { target.loadRadioTracks(radio, cursor) }

    override suspend fun searchLyrics(query: String, cursor: String?): FeedPage<Lyrics> =
        guarded { target.searchLyrics(query, cursor) }

    override suspend fun lyricsForTrack(track: Track, cursor: String?): FeedPage<Lyrics> =
        guarded { target.lyricsForTrack(track, cursor) }

    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics =
        guarded { target.loadLyrics(lyrics) }

    override suspend fun backgroundsForTrack(track: Track, extensionId: String): List<PlayerBackground> =
        guarded { target.backgroundsForTrack(track, extensionId) }

    override suspend fun loadBackground(background: PlayerBackground): PlayerBackground =
        guarded { target.loadBackground(background) }

    override suspend fun shareUrl(item: Actionable): String =
        guarded { target.shareUrl(item) }

    override suspend fun resolveLink(url: String): DeepLinkTarget? =
        guarded { target.resolveLink(url) }

    override suspend fun loadImage(id: String): ImageSource? =
        guarded { target.loadImage(id)?.takeUnless { it is ImageSource.Custom } }

    override suspend fun isLiked(item: Actionable): Boolean =
        guarded { target.isLiked(item) }

    override suspend fun isSaved(item: Actionable): Boolean =
        guarded { target.isSaved(item) }

    override suspend fun isFollowing(item: Actionable): Boolean =
        guarded { target.isFollowing(item) }

    override suspend fun followCount(item: Actionable): Long? =
        guarded { target.followCount(item) }

    override suspend fun isHidden(item: Actionable): Boolean =
        guarded { target.isHidden(item) }
}

/** Builds a JSON [EchoTestHttpResponse] (`Content-Type: application/json`). See [EchoTestConfig.http]. */
public fun jsonResponse(
    body: String,
    statusCode: Int = 200,
    headers: Map<String, List<String>> = emptyMap(),
): EchoTestHttpResponse = EchoTestHttpResponse(
    statusCode = statusCode,
    headers = mapOf("Content-Type" to listOf("application/json")) + headers,
    body = body.encodeToByteArray(),
)

/** Builds an HTML [EchoTestHttpResponse] (`Content-Type: text/html; charset=utf-8`). See [EchoTestConfig.http]. */
public fun htmlResponse(
    body: String,
    statusCode: Int = 200,
    headers: Map<String, List<String>> = emptyMap(),
): EchoTestHttpResponse = EchoTestHttpResponse(
    statusCode = statusCode,
    headers = mapOf("Content-Type" to listOf("text/html; charset=utf-8")) + headers,
    body = body.encodeToByteArray(),
)

/**
 * Convenience builder creating a text [EchoTestHttpResponse][dev.brahmkshatriya.echo.testing.EchoTestHttpResponse] with the given [contentType].
 */
public fun textResponse(
    body: String,
    statusCode: Int = 200,
    contentType: String = "text/plain; charset=utf-8",
    headers: Map<String, List<String>> = emptyMap(),
): EchoTestHttpResponse = EchoTestHttpResponse(
    statusCode = statusCode,
    headers = mapOf("Content-Type" to listOf(contentType)) + headers,
    body = body.encodeToByteArray(),
)

/**
 * Convenience builder creating a binary [EchoTestHttpResponse][dev.brahmkshatriya.echo.testing.EchoTestHttpResponse] with the given [contentType].
 */
public fun bytesResponse(
    body: ByteArray,
    statusCode: Int = 200,
    contentType: String = "application/octet-stream",
    headers: Map<String, List<String>> = emptyMap(),
): EchoTestHttpResponse = EchoTestHttpResponse(
    statusCode = statusCode,
    headers = mapOf("Content-Type" to listOf(contentType)) + headers,
    body = body,
)
