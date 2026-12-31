package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.dsl.EchoExtensionRuntime
import dev.brahmkshatriya.echo.host.EchoNativeDriverHost
import dev.brahmkshatriya.echo.host.LoadedWasmEchoExtension
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Track
import kotlinx.coroutines.flow.Flow

/**
 * Handle exposing every Echo extension operation uniformly across local Wasm workers
 * ([LoadedWasmEchoExtension]), lazy handles, and remote `echo-core` mirrors.
 */
interface EchoExtensionHandle : EchoExtensionRuntime {
    val needsMaterializedLocalCovers: Boolean

    val driverHost: EchoNativeDriverHost?
        get() = null

    fun pinActive(): AutoCloseable = AutoCloseable {}

    fun pinDriverHost(): AutoCloseable = AutoCloseable {}

    suspend fun updateNetworkState(state: NetworkState): Unit = setNetworkState(state)

    fun openBackgroundEvents(): Flow<ExtensionEvent> = openBackgroundEventsFlow()

    suspend fun shutdown()
}

/**
 * Shared base delegating runtime methods to [EchoExtensionRuntime] while emitting automatic
 * playlist/Library invalidations after direct playlist mutations.
 */
abstract class BaseEchoExtensionHandle(
    protected val runtime: EchoExtensionRuntime,
    private val onFeedInvalidated: suspend (ExtensionEvent.FeedInvalidated) -> Unit = {},
) : EchoExtensionHandle, EchoExtensionRuntime by runtime {
    final override suspend fun createPlaylist(title: String, description: String?): Playlist =
        runtime.createPlaylist(title, description).also { invalidateLibrary() }

    final override suspend fun deletePlaylist(playlist: Playlist) {
        runtime.deletePlaylist(playlist)
        invalidateMediaItem(playlist.id)
    }

    final override suspend fun editPlaylistMetadata(playlist: Playlist, title: String, description: String?) {
        runtime.editPlaylistMetadata(playlist, title, description)
        invalidateMediaItem(playlist.id)
    }

    final override suspend fun addPlaylistTracks(
        playlist: Playlist,
        existing: List<Track>,
        index: Int,
        newTracks: List<Track>,
    ) {
        runtime.addPlaylistTracks(playlist, existing, index, newTracks)
        invalidateMediaItem(playlist.id)
    }

    final override suspend fun removePlaylistTracks(
        playlist: Playlist,
        existing: List<Track>,
        indices: List<Int>,
    ) {
        runtime.removePlaylistTracks(playlist, existing, indices)
        invalidateMediaItem(playlist.id)
    }

    final override suspend fun movePlaylistTrack(
        playlist: Playlist,
        existing: List<Track>,
        fromIndex: Int,
        toIndex: Int,
    ) {
        runtime.movePlaylistTrack(playlist, existing, fromIndex, toIndex)
        invalidateMediaItem(playlist.id)
    }

    final override suspend fun editPlaylistCover(playlist: Playlist, bytes: ByteArray, mimeType: String) {
        runtime.editPlaylistCover(playlist, bytes, mimeType)
        invalidateMediaItem(playlist.id)
    }

    final override suspend fun editPlaylistPrivacy(playlist: Playlist, isPrivate: Boolean) {
        runtime.editPlaylistPrivacy(playlist, isPrivate)
        invalidateMediaItem(playlist.id)
    }

    private suspend fun invalidateLibrary() {
        onFeedInvalidated(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.Library))
    }

    private suspend fun invalidateMediaItem(itemId: String) {
        onFeedInvalidated(
            ExtensionEvent.FeedInvalidated(
                scope = ExtensionEvent.FeedInvalidated.Scope.MediaItem,
                feedId = itemId,
            ),
        )
    }
}

/**
 * [EchoExtensionHandle] adapter delegating calls to a sandboxed [LoadedWasmEchoExtension].
 */
class WasmEchoExtensionHandle(
    private val delegate: LoadedWasmEchoExtension,
    onFeedInvalidated: suspend (ExtensionEvent.FeedInvalidated) -> Unit = {},
) : BaseEchoExtensionHandle(delegate, onFeedInvalidated) {
    override val needsMaterializedLocalCovers: Boolean get() = true
    override val driverHost: EchoNativeDriverHost? get() = delegate.driverHost
    val supportsConcurrentInvocations: Boolean get() = delegate.supportsConcurrentInvocations

    val loadedDelegate: LoadedWasmEchoExtension get() = delegate

    fun detachDriverHostOwnership(): EchoNativeDriverHost? = delegate.detachDriverHostOwnership()

    override suspend fun shutdown() = delegate.shutdown()
}
