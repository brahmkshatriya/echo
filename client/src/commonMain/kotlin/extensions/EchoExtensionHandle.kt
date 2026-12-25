package dev.brahmkshatriya.echo.app.extensions

import dev.brahmkshatriya.echo.dsl.EchoExtensionRuntime
import dev.brahmkshatriya.echo.dsl.EchoRuntimeInstance
import dev.brahmkshatriya.echo.host.LoadedWasmEchoExtension
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.Track
import kotlinx.coroutines.flow.Flow

/**
 * Runtime-agnostic handle exposing every Echo extension operation uniformly across
 * [LoadedWasmEchoExtension] (Wasm) and [EchoRuntimeInstance] (Native / Built-in).
 */
interface EchoExtensionHandle : EchoExtensionRuntime<FeedItem> {
    val needsMaterializedLocalCovers: Boolean

    suspend fun deselected() {}

    suspend fun updateNetworkState(state: NetworkState): Unit = setNetworkState(state)

    fun openEventStream(): Flow<ExtensionEvent> = openEventStreamFlow()

    suspend fun shutdown()
}

/**
 * Shared base delegating runtime methods to [EchoExtensionRuntime] while emitting automatic
 * playlist/Library invalidations after direct playlist mutations.
 */
abstract class BaseEchoExtensionHandle(
    protected val runtime: EchoExtensionRuntime<FeedItem>,
    private val onFeedInvalidated: suspend (ExtensionEvent.FeedInvalidated) -> Unit = {},
) : EchoExtensionHandle, EchoExtensionRuntime<FeedItem> by runtime {
    final override suspend fun createPlaylist(title: String, description: String?): Playlist =
        runtime.createPlaylist(title, description).also { invalidateLibrary() }

    final override suspend fun deletePlaylist(playlist: Playlist) {
        runtime.deletePlaylist(playlist)
        invalidatePlaylist(playlist.id, includeLibrary = true)
    }

    final override suspend fun editPlaylistMetadata(playlist: Playlist, title: String, description: String?) {
        runtime.editPlaylistMetadata(playlist, title, description)
        invalidatePlaylist(playlist.id, includeLibrary = true)
    }

    final override suspend fun addPlaylistTracks(
        playlist: Playlist,
        existing: List<Track>,
        index: Int,
        newTracks: List<Track>,
    ) {
        runtime.addPlaylistTracks(playlist, existing, index, newTracks)
        invalidatePlaylist(playlist.id)
    }

    final override suspend fun removePlaylistTracks(
        playlist: Playlist,
        existing: List<Track>,
        indices: List<Int>,
    ) {
        runtime.removePlaylistTracks(playlist, existing, indices)
        invalidatePlaylist(playlist.id)
    }

    final override suspend fun movePlaylistTrack(
        playlist: Playlist,
        existing: List<Track>,
        fromIndex: Int,
        toIndex: Int,
    ) {
        runtime.movePlaylistTrack(playlist, existing, fromIndex, toIndex)
        invalidatePlaylist(playlist.id)
    }

    final override suspend fun editPlaylistCover(playlist: Playlist, bytes: ByteArray, mimeType: String) {
        runtime.editPlaylistCover(playlist, bytes, mimeType)
        invalidatePlaylist(playlist.id, includeLibrary = true)
    }

    final override suspend fun editPlaylistPrivacy(playlist: Playlist, isPrivate: Boolean) {
        runtime.editPlaylistPrivacy(playlist, isPrivate)
        invalidatePlaylist(playlist.id, includeLibrary = true)
    }

    private suspend fun invalidateLibrary() {
        onFeedInvalidated(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.Library))
    }

    private suspend fun invalidatePlaylist(playlistId: String, includeLibrary: Boolean = false) {
        onFeedInvalidated(
            ExtensionEvent.FeedInvalidated(
                scope = ExtensionEvent.FeedInvalidated.Scope.Playlist,
                feedId = playlistId,
            ),
        )
        if (includeLibrary) invalidateLibrary()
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

    override suspend fun shutdown() = delegate.shutdown()
}

/**
 * [EchoExtensionHandle] adapter delegating calls to an in-process [EchoRuntimeInstance].
 */
class NativeEchoExtensionHandle(
    private val delegate: EchoRuntimeInstance<FeedItem>,
    private val onDeselectedHooks: List<suspend () -> Unit> = emptyList(),
    onFeedInvalidated: suspend (ExtensionEvent.FeedInvalidated) -> Unit = {},
) : BaseEchoExtensionHandle(delegate, onFeedInvalidated) {
    override val needsMaterializedLocalCovers: Boolean get() = false

    override suspend fun deselected() {
        for (hook in onDeselectedHooks) hook()
    }

    override suspend fun shutdown() = delegate.stop()
}
