package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.models.Account
import dev.brahmkshatriya.echo.models.ActionContext
import dev.brahmkshatriya.echo.models.Actionable
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.AuthMethodSpec
import dev.brahmkshatriya.echo.models.AuthResult
import dev.brahmkshatriya.echo.models.BackgroundScope
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.CliCommandInput
import dev.brahmkshatriya.echo.models.CliCommandResult
import dev.brahmkshatriya.echo.models.CliCommandSpec
import dev.brahmkshatriya.echo.models.CustomActionSpec
import dev.brahmkshatriya.echo.models.DeepLinkTarget
import dev.brahmkshatriya.echo.models.EchoError
import dev.brahmkshatriya.echo.models.EchoPlayerDeckConfig
import dev.brahmkshatriya.echo.models.EchoPlayerDeckCreated
import dev.brahmkshatriya.echo.models.EchoPlayerDeckPollResult
import dev.brahmkshatriya.echo.models.EchoPlayerEngineDescriptor
import dev.brahmkshatriya.echo.models.EchoPlayerSource
import dev.brahmkshatriya.echo.models.EchoUiActionResponse
import dev.brahmkshatriya.echo.models.EchoUiSurface
import dev.brahmkshatriya.echo.models.EchoUiSurfaceId
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.ExtensionEventReader
import dev.brahmkshatriya.echo.models.ExtensionInfo
import dev.brahmkshatriya.echo.models.FeedItem
import dev.brahmkshatriya.echo.models.FeedPage
import dev.brahmkshatriya.echo.models.FeedRef
import dev.brahmkshatriya.echo.models.ImageSource
import dev.brahmkshatriya.echo.models.Lyrics
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.PlayerBackground
import dev.brahmkshatriya.echo.models.Playlist
import dev.brahmkshatriya.echo.models.QuickSearchItem
import dev.brahmkshatriya.echo.models.Radio
import dev.brahmkshatriya.echo.models.SettingSchemaItem
import dev.brahmkshatriya.echo.models.StreamMedia
import dev.brahmkshatriya.echo.models.Streamable
import dev.brahmkshatriya.echo.models.Tab
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.models.TrackPlaybackDetails
import dev.brahmkshatriya.echo.models.TrackerScope
import dev.brahmkshatriya.echo.models.WebViewResult
import dev.brahmkshatriya.echo.models.asException
import dev.brahmkshatriya.echo.models.asFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

internal fun unsupported(message: String? = null): Nothing =
    throw if (message == null) {
        EchoError.NotSupported.asException()
    } else {
        EchoError.NotSupported.asException(message)
    }

internal fun <T : Any> T?.requireSupported(message: String? = null): T =
    this ?: unsupported(message)

internal suspend fun <A> BoundFeed<A>?.loadTabsOrEmpty(arg: A): List<Tab> =
    this?.tabs(arg) ?: emptyList()

internal suspend fun <A> BoundFeed<A>?.loadPageOrUnsupported(
    arg: A,
    tab: Tab?,
    cursor: String?,
): FeedPage<FeedItem> = this?.page(arg, tab, cursor) ?: unsupported()

internal suspend fun ToggleActionRegistrar?.requireToggleCheck(item: Actionable): Boolean =
    this?.checkHandler.requireSupported()(item)

internal suspend fun ToggleActionRegistrar?.requireToggleSet(item: Actionable, active: Boolean) {
    this?.setHandler.requireSupported()(item, active)
}

/**
 * Live instantiated Echo extension backing host dispatch and sandboxed Wasm CBOR bridges.
 *
 * For testing extensions without running the Echo app, use `ExtensionDefinition.test(start = true) { ... }`
 * from `dev.brahmkshatriya.echo:test`.
 *
 * @property info Extension runtime metadata.
 * @property capabilities Inferred [Capability] flags registered inside [extension].
 * @property settingsSchema Declarative [SettingSchemaItem] tree emitted for Echo's settings UI.
 * @property authMethods Registered [AuthMethodSpec] flows shown on the login screen.
 * @property customActions Registered [CustomActionSpec] menu entries.
 * @property trackerScope Playback observation scope declared via `tracker { scope = ... }`, or `null`.
 */
public class EchoRuntimeInstance private constructor(
    private val runtime: BuiltEchoRuntime,
) : EchoExtensionRuntime {
    override val info: ExtensionInfo = runtime.info
    override val capabilities: Set<Capability> = runtime.capabilities
    override val settingsSchema: List<SettingSchemaItem> = runtime.settingsSchema
    override val authMethods: List<AuthMethodSpec> = runtime.authMethods
    override val customActions: List<CustomActionSpec> = runtime.customActions
    override val trackerScope: TrackerScope? = runtime.trackerScope
    override val trackerProgressIntervalMs: Long? = runtime.trackerProgressIntervalMs
    override val backgroundScope: BackgroundScope? = runtime.backgroundScope
    override val playerEngineDescriptor: EchoPlayerEngineDescriptor? = runtime.playerReg?.descriptor
    override val cliCommands: List<CliCommandSpec> = runtime.cliCommands
    override val hasSettingChangeListeners: Boolean
        get() = runtime.settingChangeListeners.isNotEmpty() || runtime.settingEntries.values.any { it.hasListeners }
    override val maxWorkers: Int = runtime.maxWorkers

    private inline fun <reified M : RegisteredAuthMethod> requireAuthMethod(
        id: String,
        kind: String,
    ): M = runtime.authReg?.methods?.get(id) as? M ?: unsupported("Unknown $kind method: $id")

    /** Invokes all registered `onStart` lifecycle hooks. */
    override suspend fun start() {
        for (hook in runtime.onStartHooks) hook()
    }

    /** Invokes all registered `onStop` lifecycle hooks before disposal. */
    override suspend fun stop() {
        for (hook in runtime.onStopHooks) hook()
    }

    /** Invokes all registered `onSelected` lifecycle hooks when the user selects this extension. */
    override suspend fun selected() {
        for (hook in runtime.onSelectedHooks) hook()
    }

    override suspend fun updateSetting(key: String, encodedValue: String?) {
        applySettingSnapshotUpdate(key, encodedValue)
    }

    /**
     * Applies a host-pushed setting update. When [encodedValue] is non-null, updates the snapshot
     * and notifies matching [SettingProperty.onChange][dev.brahmkshatriya.echo.dsl.SettingProperty.onChange] listeners; when `null`, removes [key]
     * (reverting `.value` to its default) and invokes matching `SettingProperty.onChange` listeners
     * with the property's default value, followed by any global `settings.onChange` listeners.
     */
    public suspend fun applySettingSnapshotUpdate(key: String, encodedValue: String?) {
        if (encodedValue == null) {
            runtime.settingsSnapshot.remove(key)
            runtime.settingEntries[key]?.notifyResetToDefault()
        } else {
            runtime.settingsSnapshot.put(key, encodedValue)
            runtime.settingEntries[key]?.notifyFromRaw(encodedValue)
        }
        for (listener in runtime.settingChangeListeners) {
            listener(key, encodedValue)
        }
    }

    /** Executes the action button handler registered under setting [key]. */
    override suspend fun invokeSettingAction(key: String) {
        runtime.settingActions[key].requireSupported("Unknown setting action: $key")()
    }

    override suspend fun setNetworkState(state: NetworkState) {
        updateNetworkState(state)
    }

    /** Updates the live [NetworkState][dev.brahmkshatriya.echo.models.NetworkState] visible through [EchoScope.network][dev.brahmkshatriya.echo.dsl.EchoScope.network]. */
    public fun updateNetworkState(state: NetworkState) {
        runtime.networkImpl.state = state
    }

    /** Loads tabs registered for the Home feed (empty list if none). */
    override suspend fun homeTabs(): List<Tab> =
        runtime.homeReg.loadTabsOrEmpty(Unit)

    /** Loads a page of the Home feed for [tab] and [cursor]. */
    override suspend fun homePage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        runtime.homeReg.loadPageOrUnsupported(Unit, tab, cursor)

    /** Loads tabs registered for the Library feed (empty list if none). */
    override suspend fun libraryTabs(): List<Tab> =
        runtime.libraryReg.loadTabsOrEmpty(Unit)

    /** Loads a page of the Library feed for [tab] and [cursor]. */
    override suspend fun libraryPage(tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        runtime.libraryReg.loadPageOrUnsupported(Unit, tab, cursor)

    /** Requests autocomplete/history search suggestions for [query]. */
    override suspend fun quickSearch(query: String): List<QuickSearchItem> =
        runtime.searchReg?.suggestionsLoader.requireSupported()(query)

    /** Deletes a history search suggestion [item] when supported. */
    override suspend fun deleteQuickSearch(item: QuickSearchItem) {
        runtime.searchReg?.deleteSuggestionHandler?.invoke(item)
    }

    /** Loads search result tabs for [query] (empty list if none). */
    override suspend fun searchTabs(query: String): List<Tab> =
        runtime.searchReg?.feed.loadTabsOrEmpty(query)

    /** Loads cursor-paginated search results for [query], [tab], and [cursor]. */
    override suspend fun searchResults(
        query: String,
        tab: Tab?,
        cursor: String?,
    ): FeedPage<FeedItem> = runtime.searchReg?.feed.loadPageOrUnsupported(query, tab, cursor)

    /** Loads tabs registered for dynamic child feed [ref] (empty list if none). */
    override suspend fun loadFeedTabs(ref: FeedRef): List<Tab> =
        runtime.feedsReg.loadTabsOrEmpty(ref)

    /** Resolves a dynamic child feed identified by [ref]. */
    override suspend fun loadFeed(
        ref: FeedRef,
        tab: Tab?,
        cursor: String?,
    ): FeedPage<FeedItem> = runtime.feedsReg.loadPageOrUnsupported(ref, tab, cursor)

    /** Loads full metadata (and [Track.streamables][dev.brahmkshatriya.echo.models.Track.streamables] when streaming is supported) for [track]. */
    override suspend fun loadTrack(track: Track): Track =
        runtime.trackReg?.loadHandler.requireSupported()(track)

    /** Resolves [streamable] on [track] into a playable [StreamMedia][dev.brahmkshatriya.echo.models.StreamMedia]. */
    override suspend fun resolveStream(track: Track, streamable: Streamable): StreamMedia =
        runtime.trackReg?.streamHandler.requireSupported()(track, streamable)

    /** Loads chapter/sponsor markers for [track]. */
    override suspend fun loadTrackChapters(track: Track): List<Chapter> =
        runtime.trackReg?.chaptersHandler.requireSupported()(track)

    /** Loads tabs registered for [track]'s related feed (empty list if none). */
    override suspend fun loadTrackFeedTabs(track: Track): List<Tab> =
        runtime.trackReg?.feed.loadTabsOrEmpty(track)

    /** Loads related shelves beneath [track]. */
    override suspend fun loadTrackFeed(track: Track, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        runtime.trackReg?.feed.loadPageOrUnsupported(track, tab, cursor)

    /** Loads full metadata for [album]. */
    override suspend fun loadAlbum(album: Album): Album =
        runtime.albumReg?.loadHandler.requireSupported()(album)

    /** Loads cursor-paginated tracks for [album]. */
    override suspend fun loadAlbumTracks(album: Album, cursor: String?): FeedPage<Track> =
        runtime.albumReg?.tracksHandler.requireSupported()(album, cursor)

    /** Loads tabs registered for [album]'s related feed (empty list if none). */
    override suspend fun loadAlbumFeedTabs(album: Album): List<Tab> =
        runtime.albumReg?.feed.loadTabsOrEmpty(album)

    /** Loads related shelves beneath [album]. */
    override suspend fun loadAlbumFeed(album: Album, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        runtime.albumReg?.feed.loadPageOrUnsupported(album, tab, cursor)

    /** Loads full metadata for [artist]. */
    override suspend fun loadArtist(artist: Artist): Artist =
        runtime.artistReg?.loadHandler.requireSupported()(artist)

    /** Loads tabs registered for [artist]'s feed (empty list if none). */
    override suspend fun loadArtistFeedTabs(artist: Artist): List<Tab> =
        runtime.artistReg?.feed.loadTabsOrEmpty(artist)

    /** Loads cursor-paginated shelves for [artist]. */
    override suspend fun loadArtistFeed(artist: Artist, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        runtime.artistReg?.feed.loadPageOrUnsupported(artist, tab, cursor)

    /** Loads full metadata for [playlist]. */
    override suspend fun loadPlaylist(playlist: Playlist): Playlist =
        runtime.playlistReg?.loadHandler.requireSupported()(playlist)

    /** Loads cursor-paginated tracks for [playlist]. */
    override suspend fun loadPlaylistTracks(playlist: Playlist, cursor: String?): FeedPage<Track> =
        runtime.playlistReg?.tracksHandler.requireSupported()(playlist, cursor)

    /** Loads tabs registered for [playlist]'s related feed (empty list if none). */
    override suspend fun loadPlaylistFeedTabs(playlist: Playlist): List<Tab> =
        runtime.playlistReg?.feed.loadTabsOrEmpty(playlist)

    /** Loads related shelves beneath [playlist]. */
    override suspend fun loadPlaylistFeed(playlist: Playlist, tab: Tab?, cursor: String?): FeedPage<FeedItem> =
        runtime.playlistReg?.feed.loadPageOrUnsupported(playlist, tab, cursor)

    /** Lists editable playlists along with whether [track] is currently included in each. */
    override suspend fun editablePlaylists(track: Track?): List<Pair<Playlist, Boolean>> =
        runtime.playlistReg?.editRegistrar?.editablePlaylistsHandler.requireSupported()(track)

    /** Creates a new user playlist. */
    override suspend fun createPlaylist(title: String, description: String?): Playlist {
        val created = runtime.playlistReg?.editRegistrar?.createHandler.requireSupported()(title, description)
        runtime.playlistReg?.editRegistrar?.changedListener?.invoke(created)
        return created
    }

    /** Deletes [playlist]. */
    override suspend fun deletePlaylist(playlist: Playlist) {
        runtime.playlistReg?.editRegistrar?.deleteHandler.requireSupported()(playlist)
        runtime.playlistReg?.editRegistrar?.changedListener?.invoke(playlist)
    }

    /** Edits title/description metadata of [playlist]. */
    override suspend fun editPlaylistMetadata(playlist: Playlist, title: String, description: String?) {
        runtime.playlistReg?.editRegistrar?.editMetadataHandler.requireSupported()(playlist, title, description)
        runtime.playlistReg?.editRegistrar?.changedListener?.invoke(
            playlist.copy(title = title, description = description),
        )
    }

    /** Adds [newTracks] at [index] inside [playlist]. */
    override suspend fun addPlaylistTracks(playlist: Playlist, existing: List<Track>, index: Int, newTracks: List<Track>) {
        runtime.playlistReg?.editRegistrar?.addTracksHandler.requireSupported()(playlist, existing, index, newTracks)
        runtime.playlistReg?.editRegistrar?.changedListener?.invoke(playlist)
    }

    /** Removes tracks at [indices] from [playlist]. */
    override suspend fun removePlaylistTracks(playlist: Playlist, existing: List<Track>, indices: List<Int>) {
        runtime.playlistReg?.editRegistrar?.removeTracksHandler.requireSupported()(playlist, existing, indices)
        runtime.playlistReg?.editRegistrar?.changedListener?.invoke(playlist)
    }

    /** Moves a track inside [playlist] from [fromIndex] to [toIndex]. */
    override suspend fun movePlaylistTrack(playlist: Playlist, existing: List<Track>, fromIndex: Int, toIndex: Int) {
        runtime.playlistReg?.editRegistrar?.moveTrackHandler.requireSupported()(playlist, existing, fromIndex, toIndex)
        runtime.playlistReg?.editRegistrar?.changedListener?.invoke(playlist)
    }

    /** Replaces cover art bytes for [playlist]. */
    override suspend fun editPlaylistCover(playlist: Playlist, bytes: ByteArray, mimeType: String) {
        runtime.playlistReg?.editRegistrar?.editCoverHandler.requireSupported()(playlist, bytes, mimeType)
        runtime.playlistReg?.editRegistrar?.changedListener?.invoke(playlist)
    }

    /** Updates public/private visibility of [playlist]. */
    override suspend fun editPlaylistPrivacy(playlist: Playlist, isPrivate: Boolean) {
        runtime.playlistReg?.editRegistrar?.editPrivacyHandler.requireSupported()(playlist, isPrivate)
        runtime.playlistReg?.editRegistrar?.changedListener?.invoke(playlist)
    }

    /** Invokes registered `playlists { editing { onChanged { ... } } }` listeners. */
    override suspend fun notifyPlaylistChanged(playlist: Playlist) {
        runtime.playlistReg?.editRegistrar?.changedListener?.invoke(playlist)
    }

    /** Creates a [Radio][dev.brahmkshatriya.echo.models.Radio] station seeded from [item] and optional [context]. */
    override suspend fun radioFrom(item: Actionable, context: Actionable?): Radio =
        runtime.radioReg?.fromHandler.requireSupported()(item, context)

    /** Loads cursor-paginated tracks for [radio]. */
    override suspend fun loadRadioTracks(radio: Radio, cursor: String?): FeedPage<Track> =
        runtime.radioReg?.tracksHandler.requireSupported()(radio, cursor)

    /** Checks whether [item] is liked. */
    override suspend fun isLiked(item: Actionable): Boolean =
        runtime.actionsReg?.like.requireToggleCheck(item)

    /** Sets liked state for [item]. */
    override suspend fun setLiked(item: Actionable, liked: Boolean) {
        runtime.actionsReg?.like.requireToggleSet(item, liked)
    }

    /** Checks whether [item] is saved in the library. */
    override suspend fun isSaved(item: Actionable): Boolean =
        runtime.actionsReg?.save.requireToggleCheck(item)

    /** Saves or removes [item] in the library. */
    override suspend fun setSaved(item: Actionable, saved: Boolean) {
        runtime.actionsReg?.save.requireToggleSet(item, saved)
    }

    /** Checks whether the user follows [item]. */
    override suspend fun isFollowing(item: Actionable): Boolean =
        runtime.actionsReg?.follow.requireToggleCheck(item)

    /** Resolves optional follower count for [item]. */
    override suspend fun followCount(item: Actionable): Long? =
        runtime.actionsReg?.follow?.countHandler?.invoke(item)

    /** Follows or unfollows [item]. */
    override suspend fun setFollowing(item: Actionable, following: Boolean) {
        runtime.actionsReg?.follow.requireToggleSet(item, following)
    }

    /** Checks whether [item] is hidden. */
    override suspend fun isHidden(item: Actionable): Boolean =
        runtime.actionsReg?.hide.requireToggleCheck(item)

    /** Sets hidden state for [item]. */
    override suspend fun setHidden(item: Actionable, hidden: Boolean) {
        runtime.actionsReg?.hide.requireToggleSet(item, hidden)
    }

    /** Resolves a shareable URL for [item]. */
    override suspend fun shareUrl(item: Actionable): String =
        runtime.actionsReg?.shareResolver.requireSupported()(item)

    /** Executes custom action [id] with [context]. */
    override suspend fun invokeCustomAction(id: String, context: ActionContext) {
        val entry = runtime.actionsReg?.customHandlers?.get(id)
            .requireSupported("Unknown custom action: $id")
        entry.second(context)
    }

    /** Notifies registered `auth { onAccountChanged }` listeners with the new [account] (or `null`) and its decrypted [secrets]. */
    override suspend fun notifyAccountChanged(account: Account?, secrets: Map<String, String>) {
        val reg = runtime.authReg ?: return
        for (listener in reg.accountChangedListeners) listener(account, secrets)
    }

    /** Completes a registered [AuthMethodSpec.WebLogin][dev.brahmkshatriya.echo.models.AuthMethodSpec.WebLogin] method identified by [id]. */
    override suspend fun completeWebLogin(id: String, result: WebViewResult): AuthResult =
        requireAuthMethod<RegisteredAuthMethod.Web>(id, "webLogin").handler(result)

    /** Submits form values for a registered [AuthMethodSpec.FormLogin][dev.brahmkshatriya.echo.models.AuthMethodSpec.FormLogin] method identified by [id]. */
    override suspend fun submitFormLogin(id: String, values: Map<String, String>): AuthResult =
        requireAuthMethod<RegisteredAuthMethod.Form>(id, "formLogin").handler(values)

    /** Loads cursor-paginated lyrics candidates for [track]. */
    override suspend fun lyricsForTrack(track: Track, cursor: String?): FeedPage<Lyrics> =
        runtime.lyricsReg?.forTrackHandler.requireSupported()(track, cursor)

    /** Searches lyrics candidates by text [query]. */
    override suspend fun searchLyrics(query: String, cursor: String?): FeedPage<Lyrics> =
        runtime.lyricsReg?.searchHandler.requireSupported()(query, cursor)

    /** Loads full lyrics content for [lyrics]. */
    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics =
        runtime.lyricsReg?.loadHandler.requireSupported()(lyrics)

    /** Dispatches an active-track change (or `null` when the queue is cleared) to registered tracker listeners. */
    override suspend fun trackChanged(details: TrackPlaybackDetails?) {
        runtime.trackerReg?.trackChangedHandler?.invoke(details)
    }

    /** Dispatches a playing-state change (or `null` when the queue is cleared) to registered tracker listeners. */
    override suspend fun playingChanged(details: TrackPlaybackDetails?, isPlaying: Boolean) {
        runtime.trackerReg?.playingChangedHandler?.invoke(details, isPlaying)
    }

    /** Dispatches a playback seek event to registered tracker listeners. */
    override suspend fun seeked(details: TrackPlaybackDetails) {
        runtime.trackerReg?.seekHandler?.invoke(details)
    }

    /** Dispatches a periodic playback progress tick to registered tracker listeners. */
    override suspend fun trackerProgress(details: TrackPlaybackDetails) {
        runtime.trackerReg?.progressHandler?.invoke(details)
    }

    /** Returns the listen-marking threshold in milliseconds for [details]. */
    override suspend fun trackerMarkThresholdMs(details: TrackPlaybackDetails): Long =
        runtime.trackerReg?.markThresholdHandler.requireSupported()(details)

    /** Invokes the registered tracker mark/scrobble handler for [details]. */
    override suspend fun trackerMark(details: TrackPlaybackDetails) {
        runtime.trackerReg?.markHandler.requireSupported()(details)
    }

    /** Returns candidate player backgrounds registered via `background { forTrack { ... } }`. */
    override suspend fun backgroundsForTrack(track: Track, extensionId: String): List<PlayerBackground> =
        runtime.backgroundReg?.forTrackHandler.requireSupported()(track, extensionId)

    /** Resolves [PlayerBackground.media] via `background { load { ... } }`, or returns [background] if already resolved. */
    override suspend fun loadBackground(background: PlayerBackground): PlayerBackground =
        runtime.backgroundReg?.loadHandler?.invoke(background)
            ?: background.takeIf { it.media != null }
            ?: unsupported()

    /** Opens a persistent background [ExtensionEventReader][dev.brahmkshatriya.echo.models.ExtensionEventReader] registered via `backgroundEvents { ... }`. */
    public suspend fun openBackgroundEvents(): ExtensionEventReader =
        runtime.backgroundEventsOpener.requireSupported("Extension does not provide background events")()

    /** Opens the extension's `backgroundEvents { ... }` as a cold [Flow][kotlinx.coroutines.flow.Flow] that closes on completion or cancellation. */
    override fun openBackgroundEventsFlow(): Flow<ExtensionEvent> = flow {
        emitAll(openBackgroundEvents().asFlow())
    }

    /** Resolves an incoming deep-link [url] to a [DeepLinkTarget][dev.brahmkshatriya.echo.models.DeepLinkTarget], or `null` if unhandled. */
    override suspend fun resolveLink(url: String): DeepLinkTarget? =
        runtime.linkResolver.requireSupported()(url)

    /** Lazily resolves an [ImageSource.Custom][dev.brahmkshatriya.echo.models.ImageSource.Custom] key [id] to a concrete [ImageSource][dev.brahmkshatriya.echo.models.ImageSource], or `null` if unavailable. */
    override suspend fun loadImage(id: String): ImageSource? =
        runtime.imageLoader.requireSupported()(id)?.takeUnless { it is ImageSource.Custom }

    private fun findCustomLoginMethod(surfaceId: String): Pair<RegisteredAuthMethod.Custom, String?>? {
        val [methodId, step] = EchoUiSurfaceId.parseAuthSurface(surfaceId) ?: return null
        val method = runtime.authReg?.methods?.get(methodId) as? RegisteredAuthMethod.Custom
            ?: return null
        return method to step
    }

    override suspend fun loadUiSurface(surfaceId: String, payload: String?): EchoUiSurface? {
        findCustomLoginMethod(surfaceId)?.let { [method, step] ->
            return method.renderSurface(surfaceId, step, payload)
        }
        return runtime.uiReg?.renderSurface(surfaceId, payload)
    }

    override suspend fun invokeUiAction(
        surfaceId: String,
        actionId: String,
        payload: String?,
        values: Map<String, String>,
    ): EchoUiActionResponse {
        findCustomLoginMethod(surfaceId)?.let { [method, step] ->
            return method.invokeAction(step, actionId, payload, values)
        }
        return runtime.uiReg?.invokeAction(surfaceId, actionId, payload, values)
            ?: EchoUiActionResponse(refresh = false)
    }

    override suspend fun playerCreateDeck(config: EchoPlayerDeckConfig): EchoPlayerDeckCreated =
        runtime.playerReg.requireSupported("Extension does not provide a player engine")
            .createDeckHandler(config)

    override suspend fun playerLoad(
        deckId: String,
        source: EchoPlayerSource,
        playWhenReady: Boolean,
        uriOverride: String?,
    ) {
        runtime.playerReg.requireSupported("Extension does not provide a player engine")
            .loadHandler(deckId, source, playWhenReady, uriOverride)
    }

    override suspend fun playerPlay(deckId: String) {
        runtime.playerReg.requireSupported("Extension does not provide a player engine")
            .playHandler(deckId)
    }

    override suspend fun playerPause(deckId: String) {
        runtime.playerReg.requireSupported("Extension does not provide a player engine")
            .pauseHandler(deckId)
    }

    override suspend fun playerStop(deckId: String) {
        runtime.playerReg.requireSupported("Extension does not provide a player engine")
            .stopHandler(deckId)
    }

    override suspend fun playerSeekTo(deckId: String, positionMs: Long) {
        runtime.playerReg.requireSupported("Extension does not provide a player engine")
            .seekToHandler(deckId, positionMs)
    }

    override suspend fun playerSetVolume(deckId: String, volume: Double) {
        runtime.playerReg.requireSupported("Extension does not provide a player engine")
            .setVolumeHandler(deckId, volume)
    }

    override suspend fun playerSetMuted(deckId: String, muted: Boolean) {
        runtime.playerReg.requireSupported("Extension does not provide a player engine")
            .setMutedHandler(deckId, muted)
    }

    override suspend fun playerSetSpeed(deckId: String, speed: Double) {
        runtime.playerReg.requireSupported("Extension does not provide a player engine")
            .setSpeedHandler(deckId, speed)
    }

    override suspend fun playerSetAudioOutput(deckId: String, deviceId: String?) {
        val reg = runtime.playerReg.requireSupported("Extension does not provide a player engine")
        reg.setAudioOutputHandler?.invoke(deckId, deviceId)
    }

    override suspend fun playerPollState(deckId: String): EchoPlayerDeckPollResult =
        runtime.playerReg?.pollStateHandler
            .requireSupported("Player engine does not implement Wasm pollState")(deckId)

    override suspend fun playerCloseDeck(deckId: String) {
        runtime.playerReg.requireSupported("Extension does not provide a player engine")
            .closeDeckHandler(deckId)
    }

    override suspend fun invokeCliCommand(input: CliCommandInput): CliCommandResult =
        runtime.cliReg.requireSupported("Extension does not provide CLI commands").invoke(input)

    internal companion object {
        fun create(
            services: EchoHostServices,
            configure: EchoScope.() -> Unit,
            extraCapabilities: Set<Capability> = emptySet(),
        ): EchoRuntimeInstance =
            EchoRuntimeInstance(EchoRuntimeBuilder(services, extraCapabilities).build(configure))
    }
}
