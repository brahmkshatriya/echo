package dev.brahmkshatriya.echo.models

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Real-time event pushed from an extension to the Echo host, either inline via
 * [dev.brahmkshatriya.echo.dsl.EchoEventEmitter.emit] or through a streaming
 * [ExtensionEventReader][dev.brahmkshatriya.echo.models.ExtensionEventReader] registered with `eventStream { ... }`.
 *
 * ### Available event types
 * - [FeedInvalidated][dev.brahmkshatriya.echo.models.ExtensionEvent.FeedInvalidated]: tells Echo to refresh cached Home/Library/Playlist/Dynamic feeds
 * - [AuthStateChanged][dev.brahmkshatriya.echo.models.ExtensionEvent.AuthStateChanged]: signals session expiry, refresh, or required re-authentication
 * - [Progress][dev.brahmkshatriya.echo.models.ExtensionEvent.Progress]: incremental progress updates for long-running tasks (sync, scan, import)
 * - [LiveMetadata][dev.brahmkshatriya.echo.models.ExtensionEvent.LiveMetadata]: live stream / radio now-playing metadata changes
 * - [Custom][dev.brahmkshatriya.echo.models.ExtensionEvent.Custom]: extension-defined key-value event payload
 *
 * ```kotlin
 * // Notify the host that library content changed:
 * events.emit(
 *     ExtensionEvent.FeedInvalidated(
 *         scope = ExtensionEvent.FeedInvalidated.Scope.Library,
 *     ),
 * )
 *
 * // Report sync progress:
 * events.emit(
 *     ExtensionEvent.Progress(
 *         operationId = "sync",
 *         label = "Syncing library",
 *         completed = 5,
 *         total = 10,
 *     ),
 * )
 * ```
 */
@Serializable
public sealed interface ExtensionEvent {
    /**
     * Tells the host that cached feed content has changed and should be refreshed.
     *
     * @property scope Which feed surface(s) should be invalidated.
     * @property feedId Optional identifier narrowing invalidation (for example a playlist ID or dynamic feed ID).
     */
    @Serializable
    public data class FeedInvalidated(
        public val scope: Scope = Scope.All,
        public val feedId: String? = null,
    ) : ExtensionEvent {
        /** Feed surfaces targeted by [FeedInvalidated][dev.brahmkshatriya.echo.models.ExtensionEvent.FeedInvalidated]. */
        @Serializable
        public enum class Scope {
            /** Invalidate all cached feeds (`feedId` ignored). */
            All,
            /** Invalidate the Home feed (`feedId` ignored). */
            Home,
            /** Invalidate the Library feed (`feedId` ignored). */
            Library,
            /** Invalidate a playlist feed (`feedId` should match the playlist ID when targeting a single playlist). */
            Playlist,
            /** Invalidate a dynamic [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] feed (`feedId` should match [FeedRef.id][dev.brahmkshatriya.echo.models.FeedRef.id]). */
            Dynamic,
        }
    }

    /**
     * Signals that an account session expired, refreshed, or changed externally.
     *
     * @property accountId Optional account identifier affected by the change.
     * @property requiresReauth When `true`, prompts the host to request interactive sign-in.
     * @property message Optional user-facing explanation.
     */
    @Serializable
    public data class AuthStateChanged(
        public val accountId: String? = null,
        public val requiresReauth: Boolean = false,
        public val message: String? = null,
    ) : ExtensionEvent

    /**
     * Reports incremental progress for a long-running extension task (download, sync, scan, import).
     *
     * @property operationId Stable identifier grouping progress updates for the same operation.
     * @property label Optional human-readable status message.
     * @property completed Completed work units (for example bytes or items).
     * @property total Optional total work units, or `null` when indeterminate.
     * @property finished Set to `true` on the final update for [operationId][dev.brahmkshatriya.echo.models.ExtensionEvent.Progress.operationId].
     */
    @Serializable
    public data class Progress(
        public val operationId: String,
        public val label: String? = null,
        public val completed: Long,
        public val total: Long? = null,
        public val finished: Boolean = false,
    ) : ExtensionEvent

    /**
     * Live playback or stream metadata update (for example live radio ICY title changes or remote
     * session state).
     *
     * @property trackId Optional track identifier associated with this update.
     * @property title Optional updated track/program title.
     * @property subtitle Optional updated artist/show subtitle.
     * @property artworkUrl Optional updated artwork URL.
     * @property extras Arbitrary key-value metadata.
     */
    @Serializable
    public data class LiveMetadata(
        public val trackId: String? = null,
        public val title: String? = null,
        public val subtitle: String? = null,
        public val artworkUrl: String? = null,
        public val extras: Map<String, String> = emptyMap(),
    ) : ExtensionEvent

    /**
     * Extension-defined structured event payload for provider-specific integrations.
     *
     * @property type Stable event type name.
     * @property payload Arbitrary key-value fields.
     */
    @Serializable
    public data class Custom(
        public val type: String,
        public val payload: Map<String, String> = emptyMap(),
    ) : ExtensionEvent
}

/**
 * Host-side envelope pairing an emitted [ExtensionEvent][dev.brahmkshatriya.echo.models.ExtensionEvent] with its originating [extensionId][dev.brahmkshatriya.echo.models.EmittedExtensionEvent.extensionId].
 *
 * Not `@Serializable` (in-memory host delivery wrapper).
 */
public data class EmittedExtensionEvent(
    public val extensionId: String,
    public val event: ExtensionEvent,
)

/**
 * Pull-driven stream of [ExtensionEvent][dev.brahmkshatriya.echo.models.ExtensionEvent]s produced by an extension's `eventStream { ... }` block.
 *
 * Works uniformly across both in-process Native extensions and sandboxed Wasm extensions over
 * [dev.brahmkshatriya.echo.protocol.EchoWasmBridge].
 *
 * ```kotlin
 * class LiveRadioEvents(val api: MyApi) : ExtensionEventReader {
 *     override suspend fun next(): ExtensionEvent? {
 *         val now = api.nextLiveTrack() ?: return null
 *         return ExtensionEvent.LiveMetadata(
 *             title = now.title,
 *             subtitle = now.artist,
 *         )
 *     }
 *
 *     override suspend fun close() = api.closeLiveFeed()
 * }
 *
 * eventStream { LiveRadioEvents(api) }
 * ```
 */
public interface ExtensionEventReader {
    /** Returns the next [ExtensionEvent][dev.brahmkshatriya.echo.models.ExtensionEvent], or `null` when the stream ends. */
    public suspend fun next(): ExtensionEvent?

    /**
     * Releases underlying sockets, timers, or handles when collection ends or cancels.
     * Defaults to a no-op when no cleanup is needed.
     */
    public suspend fun close() {}
}

/**
 * Exposes an [ExtensionEventReader][dev.brahmkshatriya.echo.models.ExtensionEventReader] as a cold [Flow][kotlinx.coroutines.flow.Flow] that closes the reader on completion or cancellation.
 *
 * ```kotlin
 * reader.asFlow().collect { event ->
 *     // Handle each ExtensionEvent until next() returns null
 * }
 * ```
 */
public fun ExtensionEventReader.asFlow(): Flow<ExtensionEvent> = flow {
    try {
        while (true) {
            val event = next() ?: break
            emit(event)
        }
    } finally {
        withContext(NonCancellable) {
            close()
        }
    }
}
