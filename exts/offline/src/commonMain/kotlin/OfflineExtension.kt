package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.Extension
import dev.brahmkshatriya.echo.dsl.EchoEventEmitter
import dev.brahmkshatriya.echo.dsl.ExtensionDefinition
import dev.brahmkshatriya.echo.dsl.extension
import dev.brahmkshatriya.echo.models.ExtensionEvent
import dev.brahmkshatriya.echo.models.NetworkState
import dev.brahmkshatriya.echo.models.TrackerScope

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

private const val SCAN_PROGRESS_ID = "offline-scan"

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
 * Pure portable `.ewasm` Offline local music extension backed by Echo's host SQLite database
 * (`storage.openDatabase`) and permission-gated local file access (`files`).
 */
@Extension("echo-offline")
public val offlineExtension: ExtensionDefinition = extension {
    val eventEmitter = events
    val controller = OfflineLibraryController(
        storage = storage,
        files = files,
        onLibraryChanged = {
            eventEmitter.emit(ExtensionEvent.FeedInvalidated(ExtensionEvent.FeedInvalidated.Scope.All))
        },
        onUiStateChanged = {
            eventEmitter.emit(ExtensionEvent.UiInvalidated(surfaceId = null))
        },
        onScanProgress = { scan ->
            val rootLabel = scan.currentRootLabel?.takeIf(String::isNotBlank) ?: "local music"
            val label = when {
                !scan.isScanning -> "Scan finished"
                scan.totalFiles <= 0 -> if (scan.discoveredFiles > 0) {
                    "Discovering $rootLabel (${scan.discoveredFiles} found)"
                } else {
                    "Discovering $rootLabel…"
                }
                else -> buildString {
                    append("Scanning ").append(rootLabel)
                    if (scan.indexedTracks > 0) {
                        val word = if (scan.indexedTracks == 1) "song" else "songs"
                        append(" • ").append(scan.indexedTracks).append(' ').append(word)
                    }
                    scan.currentFileName?.takeIf(String::isNotBlank)?.let { file ->
                        append(" • ").append(file)
                    }
                }
            }
            eventEmitter.emit(
                ExtensionEvent.Progress(
                    operationId = SCAN_PROGRESS_ID,
                    label = label,
                    completed = scan.scannedFiles.toLong(),
                    total = scan.totalFiles.takeIf { it > 0 }?.toLong(),
                    finished = !scan.isScanning,
                ),
            )
        },
        httpClient = http,
        isOnline = { network.state != NetworkState.Offline },
    )
    val backend = OfflineExtensionBackend(
        controller = controller,
        renderStatusBanner = { renderCustomFeedItem(OFFLINE_STATUS_BANNER_BLOCK_ID) },
    )
    val settingsHandles = registerOfflineSettings(controller)
    registerOfflineDeclarativeUi(controller)
    registerOfflineCli(controller)

    onStart {
        controller.loadState()
        settingsHandles.syncInitialIntoController(controller)
    }

    onSelected {
        controller.onSelectedSync()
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
                "playlists" to "Playlists",
                "albums" to "Albums",
                "artists" to "Artists",
                "folders" to "Folders",
                "filesystem" to "File System",
            )
            page { tab, cursor -> backend.libraryPage(tab?.id ?: "playlists", cursor) }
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
        stream { track, _ -> controller.resolveStream(track) }
        chapters { track -> controller.resolveTrackOrAdHoc(track)?.chapters.orEmpty() }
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

    images {
        load { id -> controller.resolveCustomImage(id) }
    }

    links {
        resolve { url -> controller.resolveLocalFileLink(url) }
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

    tracker {
        scope = TrackerScope.OwnExtension
        mark {
            thresholdMs { details ->
                val duration = details.durationMs ?: 0L
                if (duration > 0L) minOf(duration / 3L, 15_000L).coerceAtLeast(1_000L) else 5_000L
            }
            handle { details ->
                if (!details.track.id.startsWith(OfflineLibraryController.AD_HOC_TRACK_ID_PREFIX)) {
                    controller.database.recordPlay(details.track.id)
                }
            }
        }
    }

    actions {
        like {
            check { item -> controller.database.isTrackLiked(item.id) }
            set { item, liked ->
                controller.database.setTrackLiked(item.id, liked)
                eventEmitter.emit(
                    ExtensionEvent.FeedInvalidated(
                        scope = ExtensionEvent.FeedInvalidated.Scope.MediaItem,
                        feedId = LIKED_PLAYLIST_ID,
                    ),
                )
            }
        }
    }
}

private suspend fun emitPlaylistInvalidation(
    events: EchoEventEmitter,
    playlistId: String,
) {
    events.emit(
        ExtensionEvent.FeedInvalidated(
            scope = ExtensionEvent.FeedInvalidated.Scope.MediaItem,
            feedId = playlistId,
        ),
    )
}
