package dev.brahmkshatriya.echo.models

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Real-time event pushed from an extension to the Echo host, either inline via
 * [EchoEventEmitter.emit][dev.brahmkshatriya.echo.dsl.EchoEventEmitter.emit] or through a streaming
 * [ExtensionEventReader] registered with `backgroundEvents { ... }`.
 *
 * - [FeedInvalidated]: refreshes cached Home/Library/MediaItem/Dynamic feeds
 * - [Progress]: reports incremental task progress (sync, scan, import)
 * - [LiveMetadata]: updates live stream / radio now-playing metadata
 * - [UiInvalidated]: refreshes mounted declarative UI surfaces (`ui`, `settings.custom`, `auth.customLogin`)
 *
 * To request sign-in when a session expires, call [EchoAccounts.requestReauth][dev.brahmkshatriya.echo.dsl.EchoAccounts.requestReauth].
 * See [EchoEventEmitter][dev.brahmkshatriya.echo.dsl.EchoEventEmitter] and [ExtensionEventReader] for examples.
 *
 * @see dev.brahmkshatriya.echo.dsl.EchoEventEmitter
 * @see ExtensionEventReader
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
            /**
             * Invalidate a [MediaItem][dev.brahmkshatriya.echo.models.MediaItem] (`Track`, `Album`,
             * `Artist`, `Playlist`, or `Radio`), reloading its open detail page, any feed displaying
             * that item, and cached Library pages (`feedId` should match the item ID, or `null` for
             * all media items).
             */
            MediaItem,
            /** Invalidate a dynamic [FeedRef][dev.brahmkshatriya.echo.models.FeedRef] feed (`feedId` should match [FeedRef.id][dev.brahmkshatriya.echo.models.FeedRef.id]). */
            Dynamic,
        }
    }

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
     * Signals that one or all declarative UI surfaces (`ui { ... }`) have fresh state and should
     * be re-fetched by the host UI.
     *
     * @property surfaceId Specific surface ID to refresh (e.g., [EchoUiSurfaceId.setting], [EchoUiSurfaceId.block], [EchoUiSurfaceId.screen], or [EchoUiSurfaceId.auth]), or
     * `null` to refresh every mounted declarative surface for this extension.
     */
    @Serializable
    public data class UiInvalidated(
        public val surfaceId: String? = null,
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
 * Pull-driven stream of [ExtensionEvent]s produced by an extension's `backgroundEvents { ... }`
 * block (keeps the extension running once started, disabling idle hibernation).
 *
 * ```kotlin
 * backgroundEvents {
 *     var sent = false
 *     object : ExtensionEventReader {
 *         override suspend fun next(): ExtensionEvent? {
 *             if (sent) return null
 *             sent = true
 *             return ExtensionEvent.LiveMetadata(title = "Live Show", subtitle = "DJ Nova")
 *         }
 *         override suspend fun close() {}
 *     }
 * }
 * ```
 *
 * @see dev.brahmkshatriya.echo.dsl.EchoScope.backgroundEvents
 * @see ExtensionEvent
 * @see asFlow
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
