package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.app.extensions.BuiltInExtensionRegistration
import dev.brahmkshatriya.echo.app.extensions.NativeActionIcon
import dev.brahmkshatriya.echo.app.extensions.NativeEchoScope
import dev.brahmkshatriya.echo.app.extensions.NativeItemAction
import dev.brahmkshatriya.echo.app.extensions.nativeExtension
import dev.brahmkshatriya.echo.dsl.EchoEventEmitter
import dev.brahmkshatriya.echo.host.ECHO_NATIVE_ABI_VERSION
import dev.brahmkshatriya.echo.manifest.EchoAuthor
import dev.brahmkshatriya.echo.manifest.EchoExtensionEntry
import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.manifest.EchoRuntimeKind
import dev.brahmkshatriya.echo.models.Album
import dev.brahmkshatriya.echo.models.Artist
import dev.brahmkshatriya.echo.models.Capability
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.MediaItem
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.Track
import dev.brahmkshatriya.echo.offline.audio.EchoOriginMetadata
import dev.brahmkshatriya.echo.offline.source.createPlatformLocalMusicSource
import dev.brahmkshatriya.echo.offline.ui.OfflineMusicFoldersSettingsUi
import echo.offline.generated.resources.Res as OfflineRes

private const val OFFLINE_PACKAGE_ID = "dev.brahmkshatriya.echo.builtin.offline"
internal const val PAGE_SIZE = 60
internal const val PLAY_PAGE_SIZE = 200

internal const val FEED_SONGS = "offline:songs"
internal const val FEED_SONGS_ADDED = "offline:songs:added"
internal const val FEED_PLAY_SONGS = "offline:play:songs"
internal const val FEED_ALBUMS = "offline:albums"
internal const val FEED_ARTISTS = "offline:artists"
internal const val FEED_FOLDER = "offline:folder"
internal const val FEED_FOLDER_PLAY = "offline:folder:play"
internal const val FEED_GENRES = "offline:genres"
internal const val FEED_GENRE = "offline:genre"
internal const val FEED_GENRE_PLAY = "offline:genre:play"
internal const val FEED_LYRICS = "offline:songs:lyrics"
internal const val FEED_LYRICS_PLAY = "offline:play:lyrics"
internal const val FEED_DECADE = "offline:decade"
internal const val FEED_DECADE_PLAY = "offline:decade:play"
internal const val FEED_ARTIST_TRACKS = "offline:artist:tracks"

internal val GENRE_PALETTE = listOf(
    "#D946EF",
    "#EC4899",
    "#F97316",
    "#EAB308",
    "#22C55E",
    "#14B8A6",
    "#06B6D4",
    "#3B82F6",
    "#6366F1",
    "#8B5CF6",
)

/**
 * Registers the Offline local music extension through Echo's standard [nativeExtension] contract.
 */
fun offlineBuiltInExtension(): BuiltInExtensionRegistration {
    val entry = EchoExtensionEntry(
        id = OFFLINE_EXTENSION_ID,
        name = "Offline",
        description = "Play and organize local audio files with embedded tags, synced lyrics, ReplayGain, and playlists.",
        icon = "files/icon.png",
        tags = listOf("Offline", "Local", "Audio", "Lyrics"),
    )
    val manifest = EchoManifest(
        packageId = OFFLINE_PACKAGE_ID,
        version = "0.1.0",
        versionCode = 1,
        runtime = EchoRuntimeKind.Native,
        abiVersion = ECHO_NATIVE_ABI_VERSION,
        authors = listOf(EchoAuthor(name = "Echo Team")),
        license = "GPL-3.0",
        extensions = listOf(entry),
    )

    val definition = nativeExtension {
        val controller = OfflineLibraryController(
            storage = hostStorage,
            source = createPlatformLocalMusicSource(hostStorage),
            onLibraryChanged = {
                events.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All))
            },
            onArtistImagesUpdated = {
                events.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.Home))
                events.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.Library))
                events.emit(
                    ExtensionEvent.FeedInvalidated(
                        scope = ExtensionEvent.FeedInvalidated.Scope.Dynamic,
                        feedId = FEED_ARTISTS,
                    ),
                )
            },
            httpClient = http,
            isOnline = { network.state != NetworkState.Offline },
        )
        val backend = OfflineExtensionBackend(controller, history)
        configureOfflineExtension(backend, controller)
    }

    return BuiltInExtensionRegistration(
        manifest = manifest,
        entry = entry,
        capabilities = setOf(Capability.ComposeFeed),
        canDisable = true,
        nativeDefinition = definition,
        iconLoader = { OfflineRes.readBytes("files/icon.png") },
    )
}

private fun NativeEchoScope.configureOfflineExtension(
    backend: OfflineExtensionBackend,
    controller: OfflineLibraryController,
) {
    val eventEmitter = events
    val settingsHandles = registerOfflineSettings(controller)

    settingsUi {
        OfflineMusicFoldersSettingsUi(controller = controller)
    }

    itemActions { ctx -> buildOriginItemActions(ctx.item) }

    onStart {
        controller.loadState()
        settingsHandles.syncInitialIntoController(controller)
    }

    onSelected {
        controller.setActive(true)
    }

    onDeselected {
        controller.setActive(false)
    }

    onStop {
        controller.close()
    }

    home {
        feed {
            page { _, cursor -> backend.homePage(cursor) }
        }
    }

    library {
        feed {
            tabs(
                "songs" to "Songs",
                "albums" to "Albums",
                "artists" to "Artists",
                "playlists" to "Playlists",
                "folders" to "Folders",
                "genres" to "Genres",
            )
            page { tab, cursor -> backend.libraryPage(tab?.id ?: "songs", cursor) }
        }
    }

    feeds {
        feed { ref ->
            page { _, cursor -> backend.dynamicFeedPage(ref, cursor) }
        }
    }

    search {
        suggestions {
            load { query -> backend.searchSuggestions(query) }
        }
        feed { query ->
            tabs { offlineSearchTabs(query) }
            page { tab, cursor -> backend.searchPage(query, tab?.id, cursor) }
        }
    }

    tracks {
        load { partial -> backend.loadTrack(partial) }
        stream { track, _ -> controller.resolveStream(track.id) }
        chapters { track -> controller.database.getTrack(track.id)?.chapters.orEmpty() }
        feed { track ->
            page { _, cursor -> backend.trackRelatedPage(track, cursor) }
        }
    }

    albums {
        load { partial -> backend.loadAlbum(partial) }
        tracks { album, cursor -> backend.albumTracksPage(album, cursor) }
        feed { album ->
            page { _, cursor -> backend.albumRelatedPage(album, cursor) }
        }
    }

    artists {
        load { partial -> backend.loadArtist(partial) }
        feed { artist ->
            page { _, cursor -> backend.artistFeedPage(artist, cursor) }
        }
    }

    playlists {
        load { partial -> backend.loadPlaylist(partial) }
        tracks { playlist, cursor -> backend.playlistTracksPage(playlist, cursor) }
        editing {
            editablePlaylists { track -> backend.editablePlaylists(track) }
            create { title, desc ->
                backend.createPlaylist(title, desc).also {
                    eventEmitter.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.Library))
                }
            }
            delete { playlist ->
                backend.deletePlaylist(playlist)
                eventEmitter.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.Library))
            }
            editMetadata { playlist, title, desc ->
                backend.editPlaylistMetadata(playlist, title, desc)
                emitPlaylistInvalidation(eventEmitter, playlist.id)
            }
            addTracks { playlist, _, index, newTracks ->
                backend.addTracksToPlaylist(playlist, index, newTracks)
                emitPlaylistInvalidation(eventEmitter, playlist.id)
            }
            removeTracks { playlist, _, indices ->
                backend.removeTracksFromPlaylist(playlist, indices)
                emitPlaylistInvalidation(eventEmitter, playlist.id)
            }
            moveTrack { playlist, _, fromIndex, toIndex ->
                backend.movePlaylistTrack(playlist, fromIndex, toIndex)
                emitPlaylistInvalidation(eventEmitter, playlist.id)
            }
        }
    }

    radio {
        from { item, _ -> createOfflineRadio(item) }
        tracks { station, cursor -> backend.radioTracksPage(station, cursor) }
    }

    lyrics {
        forTrack { track, cursor -> backend.lyricsForTrack(track, cursor) }
    }

    actions {
        like {
            check { item -> controller.database.isTrackLiked(item.id) }
            set { item, liked ->
                controller.database.setTrackLiked(item.id, liked)
                val event = ExtensionEvent.FeedInvalidated(
                    scope = ExtensionEvent.FeedInvalidated.Scope.Playlist,
                    feedId = LIKED_PLAYLIST_ID,
                )
                eventEmitter.emit(event)
            }
        }
    }
}

private fun NativeEchoScope.buildOriginItemActions(item: MediaItem?): List<NativeItemAction> {
    val track = item as? Track ?: return emptyList()
    val origin = EchoOriginMetadata.decodeOrNull(
        track.extras[OfflineLibraryController.EXTRA_ORIGIN_JSON],
    ) ?: return emptyList()
    val extLabel = origin.extensionName?.takeIf { it.isNotBlank() }
        ?: resolveExtensionName(origin.extensionId)
        ?: origin.extensionId
    return listOf(
        NativeItemAction(
            id = "open-origin:${origin.extensionId}:${origin.trackId.orEmpty()}",
            label = "Open in $extLabel",
            icon = NativeActionIcon.OpenExternal,
            pillShape = true,
            onClick = { openOriginTarget(origin, track, extLabel) },
        ),
    )
}

private fun NativeEchoScope.openOriginTarget(
    origin: EchoOriginMetadata,
    sourceTrack: Track,
    extLabel: String,
) {
    val artists = origin.artists.map { Artist(id = it.id, name = it.name) }
    val targetItem: MediaItem? = when {
        !origin.trackId.isNullOrBlank() -> Track(
            id = origin.trackId,
            title = sourceTrack.title,
            cover = sourceTrack.cover,
            artists = artists.ifEmpty { sourceTrack.artists },
            album = origin.albumId?.takeIf { it.isNotBlank() }?.let { albId ->
                Album(id = albId, title = origin.albumTitle ?: albId, artists = artists)
            },
        )
        !origin.albumId.isNullOrBlank() -> Album(
            id = origin.albumId,
            title = origin.albumTitle ?: sourceTrack.title,
            cover = sourceTrack.cover,
            artists = artists,
        )
        artists.isNotEmpty() -> artists.first()
        else -> null
    }
    val opened = targetItem != null && navigator.openMedia(
        extensionId = origin.extensionId,
        item = targetItem,
        sourceUrl = origin.url.orEmpty(),
    )
    if (opened) return
    val fallbackUrl = origin.url?.trim()?.takeIf(::isSafeExternalHttpUrl)
    if (fallbackUrl != null) {
        openExternalUrl(fallbackUrl)
    } else {
        launchBackground {
            messages.show("Install or enable $extLabel to open this track")
        }
    }
}

private fun isSafeExternalHttpUrl(url: String): Boolean =
    url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

private suspend fun emitPlaylistInvalidation(
    events: EchoEventEmitter,
    playlistId: String,
) {
    events.emit(
        ExtensionEvent.FeedInvalidated(
            scope = ExtensionEvent.FeedInvalidated.Scope.Playlist,
            feedId = playlistId,
        ),
    )
    events.emit(
        ExtensionEvent.FeedInvalidated(
            scope = ExtensionEvent.FeedInvalidated.Scope.Library,
        ),
    )
}
