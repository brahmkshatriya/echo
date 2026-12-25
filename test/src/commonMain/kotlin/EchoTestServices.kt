package dev.brahmkshatriya.echo.testing

import dev.brahmkshatriya.echo.dsl.EchoCredentials
import dev.brahmkshatriya.echo.dsl.EchoExtensions
import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.dsl.RemoteExtension
import dev.brahmkshatriya.echo.manifest.EchoExtensionPermissions
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.RemoteExtensionInfo
import dev.brahmkshatriya.echo.models.StandardFeedItem
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.sandbox.EchoCrossExtensionGuard
import dev.brahmkshatriya.echo.sandbox.SandboxInMemoryEchoStorage
import dev.brahmkshatriya.echo.sandbox.resolveBoundHttpHeader
import dev.brahmkshatriya.echo.sandbox.validateBoundHttpHeader
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Outgoing HTTP or WebSocket request captured by [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime] and passed to
 * [EchoTestConfig.http][dev.brahmkshatriya.echo.testing.EchoTestConfig.http] and [EchoTestConfig.httpInterceptor][dev.brahmkshatriya.echo.testing.EchoTestConfig.httpInterceptor].
 *
 * @property method HTTP method string (e.g., `"GET"`, `"POST"`).
 * @property url Full target URL.
 * @property headers Effective request headers (including any host-injected credential headers).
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
 * Working in-memory [EchoStorage][dev.brahmkshatriya.echo.dsl.EchoStorage] used by [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime].
 *
 * Enforces the same POSIX path normalization and path-traversal checks as Echo's host storage,
 * and enforces storage permissions when configured on [EchoTestConfig][dev.brahmkshatriya.echo.testing.EchoTestConfig].
 */
public class EchoTestStorage internal constructor(
    checkAllowed: () -> Unit = {},
) : SandboxInMemoryEchoStorage(checkAllowed) {
    internal fun seedBytes(area: EchoStorage.StorageArea, path: String, bytes: ByteArray) {
        seedBytesInternal(area, path, bytes)
    }
}

/**
 * Working in-memory [EchoCredentials][dev.brahmkshatriya.echo.dsl.EchoCredentials] vault used by [EchoTestRuntime][dev.brahmkshatriya.echo.testing.EchoTestRuntime].
 *
 * Stores secrets and host-bound HTTP headers registered with [bindHttpHeader][dev.brahmkshatriya.echo.dsl.EchoCredentials.bindHttpHeader]. Bound headers are
 * automatically injected into outgoing Ktor HTTP/WebSocket requests that call `credential(name)` (or
 * `credential("package:<name>")` for [EchoTestRuntime.packageCredentials][dev.brahmkshatriya.echo.testing.EchoTestRuntime.packageCredentials]) after checking
 * `allowedHosts`, matching Echo's real host runtime.
 */
public class EchoTestCredentials internal constructor(
    private val checkAllowed: () -> Unit = {},
) : EchoCredentials {
    private data class BoundHeader(
        val headerName: String,
        val headerValue: String,
        val allowedHosts: List<String>,
    )

    private val lock = Mutex()
    private val secrets = linkedMapOf<String, String>()
    private val bindings = linkedMapOf<String, BoundHeader>()

    internal fun seedSecret(key: String, value: String) {
        secrets[key] = value
    }

    override suspend fun get(key: String): String? {
        checkAllowed()
        return lock.withLock { secrets[key] }
    }

    override suspend fun put(key: String, value: String) {
        checkAllowed()
        lock.withLock { secrets[key] = value }
    }

    override suspend fun remove(key: String) {
        checkAllowed()
        lock.withLock {
            secrets.remove(key)
            bindings.remove(key)
        }
    }

    override suspend fun bindHttpHeader(
        name: String,
        headerName: String,
        headerValue: String,
        allowedHosts: List<String>,
    ) {
        checkAllowed()
        validateBoundHttpHeader(headerName, headerValue)
        lock.withLock {
            bindings[name] = BoundHeader(headerName, headerValue, allowedHosts.toList())
        }
    }

    internal suspend fun resolveHttpHeader(name: String, url: String): Pair<String, String> {
        checkAllowed()
        val binding = lock.withLock { bindings[name] }
            ?: throw EchoError.Unauthorized.asException("Unknown credential binding '$name'")
        return resolveBoundHttpHeader(
            name = name,
            url = url,
            headerName = binding.headerName,
            headerValue = binding.headerValue,
            allowedHosts = binding.allowedHosts,
        )
    }

    /** Returns an immutable snapshot of stored secrets. */
    public suspend fun snapshot(): Map<String, String> =
        lock.withLock { secrets.toMap() }

    /** Clears all stored secrets and HTTP header bindings. */
    public suspend fun clear() {
        lock.withLock {
            secrets.clear()
            bindings.clear()
        }
    }
}

internal class EchoTestExtensions(
    private val callerId: String,
    private val permissions: EchoExtensionPermissions?,
    private val siblings: Map<String, EchoRuntimeInstance<StandardFeedItem>>,
) : EchoExtensions {
    private fun visibleSiblings(): List<EchoRuntimeInstance<StandardFeedItem>> {
        if (permissions != null && !permissions.extensions.enabled) return emptyList()
        val allowIds = permissions?.extensions?.ids.orEmpty()
        return siblings.values.filter { ext ->
            ext.info.id != callerId && (allowIds.isEmpty() || ext.info.id in allowIds)
        }
    }

    private fun EchoRuntimeInstance<StandardFeedItem>.toRemoteInfo(): RemoteExtensionInfo =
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
    private val target: EchoRuntimeInstance<StandardFeedItem>,
    override val info: RemoteExtensionInfo,
) : RemoteExtension {
    override val capabilities: Set<Capability> get() = target.capabilities

    private suspend inline fun <T> guarded(crossinline block: suspend () -> T): T =
        EchoCrossExtensionGuard.withCrossExtensionHop(callerId, target.info.id) { block() }

    override suspend fun search(query: String, tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> =
        guarded { target.searchResults(query, tab, cursor) }

    override suspend fun quickSearch(query: String): List<QuickSearchItem> =
        guarded { target.quickSearch(query) }

    override suspend fun loadTrack(track: Track): Track =
        guarded { target.loadTrack(track) }

    override suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia =
        guarded { target.resolveStream(track, streamable) }

    override suspend fun loadAlbum(album: Album): Album =
        guarded { target.loadAlbum(album) }

    override suspend fun loadArtist(artist: Artist): Artist =
        guarded { target.loadArtist(artist) }

    override suspend fun loadPlaylist(playlist: Playlist): Playlist =
        guarded { target.loadPlaylist(playlist) }

    override suspend fun searchLyrics(query: String, cursor: String?): FeedPage<Lyrics> =
        guarded { target.searchLyrics(query, cursor) }

    override suspend fun lyricsForTrack(track: Track, cursor: String?): FeedPage<Lyrics> =
        guarded { target.lyricsForTrack(track, cursor) }

    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics =
        guarded { target.loadLyrics(lyrics) }

    override suspend fun loadFeed(ref: FeedRef, tab: Tab?, cursor: String?): FeedPage<StandardFeedItem> =
        guarded { target.loadFeed(ref, tab, cursor) }
}

/**
 * Convenience builder creating a JSON [EchoTestHttpResponse][dev.brahmkshatriya.echo.testing.EchoTestHttpResponse] with `Content-Type: application/json`.
 *
 * ```kotlin
 * http { _ -> jsonResponse("""{"tracks":[]}""") }
 * ```
 */
public fun jsonResponse(
    body: String,
    statusCode: Int = 200,
    headers: Map<String, List<String>> = emptyMap(),
): EchoTestHttpResponse = EchoTestHttpResponse(
    statusCode = statusCode,
    headers = mapOf("Content-Type" to listOf("application/json")) + headers,
    body = body.encodeToByteArray(),
)

/**
 * Convenience builder creating an HTML [EchoTestHttpResponse][dev.brahmkshatriya.echo.testing.EchoTestHttpResponse] with `Content-Type: text/html; charset=utf-8`.
 *
 * ```kotlin
 * http { _ -> htmlResponse("<html><body>Hello</body></html>") }
 * ```
 */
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
