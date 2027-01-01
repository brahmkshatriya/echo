package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.dsl.EchoScope
import dev.brahmkshatriya.echo.dsl.SettingProperty
import dev.brahmkshatriya.echo.dsl.SettingsScope
import dev.brahmkshatriya.echo.offline.scanner.OfflineMetadataNormalizer

internal class OfflineSettingsHandles(
    private val migrateLegacySettings: suspend () -> Unit,
    private val readSnapshot: () -> OfflineSettings,
) {
    suspend fun syncInitialIntoController(controller: OfflineLibraryController) {
        migrateLegacySettings()
        val desired = readSnapshot()
        controller.updateSettings(rescanAfter = false) { current ->
            desired.copy(excludedFolders = current.excludedFolders)
        }
    }
}

private class ScanningSettingProps(
    val minDuration: SettingProperty<Int>,
    val excludedKeywords: SettingProperty<String>,
    val ignoreNomedia: SettingProperty<Boolean>,
    val importM3uPlaylists: SettingProperty<Boolean>,
)

private class MetadataParsingSettingProps(
    val artistDelimiters: SettingProperty<String>,
    val artistExclusions: SettingProperty<String>,
    val cleanTitles: SettingProperty<Boolean>,
    val preferAlbumArtist: SettingProperty<Boolean>,
)

private class ArtworkSettingProps(
    val fetchArtistImages: SettingProperty<Boolean>,
    val fetchAlbumTrackCovers: SettingProperty<Boolean>,
    val preferEmbeddedCover: SettingProperty<Boolean>,
)

private class MetadataAndArtworkProps(
    val parsing: MetadataParsingSettingProps,
    val artwork: ArtworkSettingProps,
)

private class DisplaySettingProps(
    val readSidecarLyrics: SettingProperty<Boolean>,
    val flatFolderView: SettingProperty<Boolean>,
)

internal fun EchoScope.registerOfflineSettings(
    controller: OfflineLibraryController,
): OfflineSettingsHandles {
    val defaults = OfflineSettings()
    var isMigratingSettings = false

    settings.custom(
        key = OFFLINE_MUSIC_FOLDERS_SETTING_KEY,
        title = "Music Folders",
    ) {
        render {
            controller.loadState()
            renderMusicFoldersSettingsCard(controller)
        }
        onAction { actionId, payload, _ ->
            handleOfflineUiAction(controller, actionId, payload)
        }
    }

    val scanningProps = settings.registerScanningSettings(controller, defaults)
    val metadataArtworkProps = settings.registerMetadataAndArtworkPage(
        controller = controller,
        defaults = defaults,
        isMigrating = { isMigratingSettings },
    )
    val displayProps = settings.registerDisplaySettings(controller, defaults)

    return OfflineSettingsHandles(
        migrateLegacySettings = {
            if (OfflineMetadataNormalizer.isLegacyDefaultDelimiters(metadataArtworkProps.parsing.artistDelimiters.value)) {
                isMigratingSettings = true
                try {
                    metadataArtworkProps.parsing.artistDelimiters.set(defaults.artistDelimiters)
                } finally {
                    isMigratingSettings = false
                }
            }
        },
        readSnapshot = {
            OfflineSettings(
                minDurationSeconds = scanningProps.minDuration.value,
                excludedKeywords = scanningProps.excludedKeywords.value,
                ignoreNomedia = scanningProps.ignoreNomedia.value,
                importM3uPlaylists = scanningProps.importM3uPlaylists.value,
                artistDelimiters = metadataArtworkProps.parsing.artistDelimiters.value,
                artistExclusions = metadataArtworkProps.parsing.artistExclusions.value,
                cleanTitles = metadataArtworkProps.parsing.cleanTitles.value,
                fetchArtistImages = metadataArtworkProps.artwork.fetchArtistImages.value,
                fetchAlbumTrackCovers = metadataArtworkProps.artwork.fetchAlbumTrackCovers.value,
                preferAlbumArtist = metadataArtworkProps.parsing.preferAlbumArtist.value,
                preferEmbeddedCover = metadataArtworkProps.artwork.preferEmbeddedCover.value,
                readSidecarLyrics = displayProps.readSidecarLyrics.value,
                flatFolderView = displayProps.flatFolderView.value,
            )
        },
    )
}

private fun SettingsScope.registerScanningSettings(
    controller: OfflineLibraryController,
    defaults: OfflineSettings,
): ScanningSettingProps = category(
    key = "scanning",
    title = "Scanning",
) {
    val minDur by slider(
        key = "min_duration_seconds",
        title = "Min track length (sec)",
        range = 0..120,
        step = 5,
        default = defaults.minDurationSeconds,
        summary = "Skip voice notes & ringtones",
    )
    minDur.onChange { seconds ->
        controller.updateSettings(rescanAfter = true, forceReparse = false) {
            it.copy(minDurationSeconds = seconds)
        }
    }

    val excludedKw by text(
        key = "excluded_keywords",
        title = "Ignore path words",
        default = defaults.excludedKeywords,
        hint = "whatsapp, call_recording, ringtone",
        summary = "Comma-separated",
    )
    excludedKw.onChange { keywords ->
        controller.updateSettings(rescanAfter = true, forceReparse = false) {
            it.copy(excludedKeywords = keywords)
        }
    }

    val ignoreNomedia by switch(
        key = "ignore_nomedia",
        title = "Respect .nomedia",
        default = defaults.ignoreNomedia,
        summary = "Skip folders with .nomedia",
    )
    ignoreNomedia.onChange { enabled ->
        controller.updateSettings(rescanAfter = true, forceReparse = false) {
            it.copy(ignoreNomedia = enabled)
        }
    }

    val importM3u by switch(
        key = "import_m3u_playlists",
        title = "Import .m3u playlists",
        default = defaults.importM3uPlaylists,
        summary = "Auto-pickup .m3u & .m3u8 files",
    )
    importM3u.onChange { enabled ->
        controller.updateSettings(rescanAfter = true, forceReparse = false) {
            it.copy(importM3uPlaylists = enabled)
        }
    }

    action(
        key = "rescan_library",
        title = "Rescan folders",
    ) {
        val started = controller.startRescanAsync(forceReparse = false)
        messages.show(if (started) "Scanning…" else "Already up to date")
    }

    ScanningSettingProps(
        minDuration = minDur,
        excludedKeywords = excludedKw,
        ignoreNomedia = ignoreNomedia,
        importM3uPlaylists = importM3u,
    )
}

private fun SettingsScope.registerMetadataAndArtworkPage(
    controller: OfflineLibraryController,
    defaults: OfflineSettings,
    isMigrating: () -> Boolean,
): MetadataAndArtworkProps = page(
    key = "metadata_artwork",
    title = "Metadata & Artwork",
    summary = "Tags, artists & covers",
) {
    val parsing = registerMetadataParsingCategory(controller, defaults, isMigrating)
    val artwork = registerArtworkCategory(controller, defaults)
    MetadataAndArtworkProps(parsing = parsing, artwork = artwork)
}

private fun SettingsScope.registerMetadataParsingCategory(
    controller: OfflineLibraryController,
    defaults: OfflineSettings,
    isMigrating: () -> Boolean,
): MetadataParsingSettingProps = category(
    key = "metadata_parsing",
    title = "Metadata",
) {
    val delimiters by text(
        key = "artist_delimiters",
        title = "Artist splitters",
        default = defaults.artistDelimiters,
        hint = OfflineMetadataNormalizer.DEFAULT_ARTIST_DELIMITERS,
        summary = "Space-separated",
    )
    delimiters.onChange { value ->
        if (isMigrating()) return@onChange
        controller.updateSettings(rescanAfter = true, forceReparse = true) {
            it.copy(artistDelimiters = value)
        }
    }

    val exclusions by text(
        key = "artist_exclusions",
        title = "Don't split artists",
        default = defaults.artistExclusions,
        hint = "AC/DC; Tyler, the Creator; Earth, Wind & Fire",
        summary = "Semicolon-separated (common bands built in)",
    )
    exclusions.onChange { value ->
        controller.updateSettings(rescanAfter = true, forceReparse = true) {
            it.copy(artistExclusions = value)
        }
    }

    val cleanTitles by switch(
        key = "clean_titles",
        title = "Clean titles & artists",
        default = defaults.cleanTitles,
        summary = "Strip junk tags & split Artist - Title",
    )
    cleanTitles.onChange { enabled ->
        controller.updateSettings(rescanAfter = true, forceReparse = true) {
            it.copy(cleanTitles = enabled)
        }
    }

    val preferAlbumArtist by switch(
        key = "prefer_album_artist",
        title = "Group by Album Artist",
        default = defaults.preferAlbumArtist,
        summary = "Stops compilations from shattering",
    )
    preferAlbumArtist.onChange { enabled ->
        controller.updateSettings(rescanAfter = true, forceReparse = true) {
            it.copy(preferAlbumArtist = enabled)
        }
    }

    MetadataParsingSettingProps(
        artistDelimiters = delimiters,
        artistExclusions = exclusions,
        cleanTitles = cleanTitles,
        preferAlbumArtist = preferAlbumArtist,
    )
}

private fun SettingsScope.registerArtworkCategory(
    controller: OfflineLibraryController,
    defaults: OfflineSettings,
): ArtworkSettingProps = category(
    key = "artwork",
    title = "Artwork",
) {
    val fetchArtistImages by switch(
        key = "fetch_artist_images",
        title = "Fetch artist photos",
        default = defaults.fetchArtistImages,
        summary = "Cached locally via Deezer",
    )
    fetchArtistImages.onChange { enabled ->
        controller.updateSettings(rescanAfter = false) {
            it.copy(fetchArtistImages = enabled)
        }
    }

    val fetchAlbumTrackCovers by switch(
        key = "fetch_album_track_covers",
        title = "Fetch missing covers",
        default = defaults.fetchAlbumTrackCovers,
        summary = "Grab missing album & track art online",
    )
    fetchAlbumTrackCovers.onChange { enabled ->
        controller.updateSettings(rescanAfter = false) {
            it.copy(fetchAlbumTrackCovers = enabled)
        }
    }

    action(
        key = "clear_artist_images",
        title = "Clear artist photos",
    ) {
        controller.clearArtistImageCache()
        messages.show("Artist photos cleared")
    }

    action(
        key = "clear_online_covers",
        title = "Clear online covers",
    ) {
        controller.clearOnlineCoverCache()
        messages.show("Online covers cleared")
    }

    val preferEmbedded by switch(
        key = "prefer_embedded_cover",
        title = "Prefer embedded art",
        default = defaults.preferEmbeddedCover,
        summary = "Off = use folder cover.jpg first",
    )
    preferEmbedded.onChange { enabled ->
        controller.updateSettings(rescanAfter = false) {
            it.copy(preferEmbeddedCover = enabled)
        }
    }

    ArtworkSettingProps(
        fetchArtistImages = fetchArtistImages,
        fetchAlbumTrackCovers = fetchAlbumTrackCovers,
        preferEmbeddedCover = preferEmbedded,
    )
}

private fun SettingsScope.registerDisplaySettings(
    controller: OfflineLibraryController,
    defaults: OfflineSettings,
): DisplaySettingProps = category(
    key = "display_maintenance",
    title = "Display",
) {
    val sidecarLrc by switch(
        key = "read_sidecar_lyrics",
        title = "Sidecar .lrc lyrics",
        default = defaults.readSidecarLyrics,
        summary = "Read .lrc files next to tracks",
    )
    sidecarLrc.onChange { enabled ->
        controller.updateSettings(rescanAfter = false) {
            it.copy(readSidecarLyrics = enabled)
        }
    }

    val flatFolders by switch(
        key = "flat_folder_view",
        title = "Flat folders",
        default = defaults.flatFolderView,
        summary = "Skip the nested folder maze",
    )
    flatFolders.onChange { enabled ->
        controller.updateSettings(rescanAfter = false) {
            it.copy(flatFolderView = enabled)
        }
    }

    DisplaySettingProps(
        readSidecarLyrics = sidecarLrc,
        flatFolderView = flatFolders,
    )
}
