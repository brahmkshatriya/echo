package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.app.extensions.NativeEchoScope
import dev.brahmkshatriya.echo.dsl.SettingProperty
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

internal fun NativeEchoScope.registerOfflineSettings(
    controller: OfflineLibraryController,
): OfflineSettingsHandles {
    val defaults = OfflineSettings()
    val hostMessages = messages

    lateinit var minDurationProp: SettingProperty<Int>
    lateinit var excludedKeywordsProp: SettingProperty<String>
    lateinit var ignoreNomediaProp: SettingProperty<Boolean>
    lateinit var artistDelimitersProp: SettingProperty<String>
    lateinit var artistExclusionsProp: SettingProperty<String>
    lateinit var cleanTitlesProp: SettingProperty<Boolean>
    lateinit var fetchArtistImagesProp: SettingProperty<Boolean>
    lateinit var preferAlbumArtistProp: SettingProperty<Boolean>
    lateinit var preferEmbeddedCoverProp: SettingProperty<Boolean>
    lateinit var readSidecarLyricsProp: SettingProperty<Boolean>
    lateinit var flatFolderViewProp: SettingProperty<Boolean>
    var isMigratingSettings = false

    settings.category(
        key = "scanning",
        title = "Scanning & Filtering",
        summary = "Control which audio files are indexed and how tags are parsed",
    ) {
        val minDur by slider(
            key = "min_duration_seconds",
            title = "Minimum track duration (seconds)",
            range = 0..120,
            step = 5,
            default = defaults.minDurationSeconds,
            summary = "Skip short voice notes, ringtones, and notification sounds",
        )
        minDurationProp = minDur
        minDur.onChange { seconds ->
            controller.updateSettings(rescanAfter = true, forceReparse = false) {
                it.copy(minDurationSeconds = seconds)
            }
        }

        val excludedKw by text(
            key = "excluded_keywords",
            title = "Excluded path keywords",
            default = defaults.excludedKeywords,
            hint = "whatsapp, call_recording, ringtone",
            summary = "Comma-separated path words to ignore while scanning",
        )
        excludedKeywordsProp = excludedKw
        excludedKw.onChange { keywords ->
            controller.updateSettings(rescanAfter = true, forceReparse = false) {
                it.copy(excludedKeywords = keywords)
            }
        }

        val ignoreNomedia by switch(
            key = "ignore_nomedia",
            title = "Respect .nomedia files",
            default = defaults.ignoreNomedia,
            summary = "Skip folders containing a .nomedia marker file",
        )
        ignoreNomediaProp = ignoreNomedia
        ignoreNomedia.onChange { enabled ->
            controller.updateSettings(rescanAfter = true, forceReparse = false) {
                it.copy(ignoreNomedia = enabled)
            }
        }

        val delimiters by text(
            key = "artist_delimiters",
            title = "Artist split delimiters",
            default = defaults.artistDelimiters,
            hint = OfflineMetadataNormalizer.DEFAULT_ARTIST_DELIMITERS,
            summary = "Space-separated separators used to split multi-artist tags",
        )
        artistDelimitersProp = delimiters
        delimiters.onChange { value ->
            if (isMigratingSettings) return@onChange
            controller.updateSettings(rescanAfter = true, forceReparse = true) {
                it.copy(artistDelimiters = value)
            }
        }

        val exclusions by text(
            key = "artist_exclusions",
            title = "Keep artist names unsplit",
            default = defaults.artistExclusions,
            hint = "AC/DC; Tyler, the Creator; Earth, Wind & Fire",
            summary = "Semicolon-separated artist names that should never be split (common bands are built in)",
        )
        artistExclusionsProp = exclusions
        exclusions.onChange { value ->
            controller.updateSettings(rescanAfter = true, forceReparse = true) {
                it.copy(artistExclusions = value)
            }
        }

        val cleanTitles by switch(
            key = "clean_titles",
            title = "Clean titles & extract artists",
            default = defaults.cleanTitles,
            summary = "Remove video/download tags, extract featured artists from title tags, and split Artist - Title tags when artist tags are missing",
        )
        cleanTitlesProp = cleanTitles
        cleanTitles.onChange { enabled ->
            controller.updateSettings(rescanAfter = true, forceReparse = true) {
                it.copy(cleanTitles = enabled)
            }
        }

        val preferAlbumArtist by switch(
            key = "prefer_album_artist",
            title = "Group albums by Album Artist",
            default = defaults.preferAlbumArtist,
            summary = "Prevents compilation and featured-artist albums from splitting apart",
        )
        preferAlbumArtistProp = preferAlbumArtist
        preferAlbumArtist.onChange { enabled ->
            controller.updateSettings(rescanAfter = true, forceReparse = true) {
                it.copy(preferAlbumArtist = enabled)
            }
        }
    }

    settings.category(
        key = "display_maintenance",
        title = "Display",
    ) {
        val fetchArtistImages by switch(
            key = "fetch_artist_images",
            title = "Fetch artist images online",
            default = defaults.fetchArtistImages,
            summary = "Look up artist portraits via Deezer and cache them locally for offline use",
        )
        fetchArtistImagesProp = fetchArtistImages
        fetchArtistImages.onChange { enabled ->
            controller.updateSettings(rescanAfter = false) {
                it.copy(fetchArtistImages = enabled)
            }
        }

        action(
            key = "clear_artist_images",
            title = "Clear artist image cache",
            summary = "Remove cached artist portraits so they can be fetched again",
        ) {
            controller.clearArtistImageCache()
            hostMessages.show("Cleared artist image cache")
        }

        val preferEmbedded by switch(
            key = "prefer_embedded_cover",
            title = "Prefer embedded album art",
            default = defaults.preferEmbeddedCover,
            summary = "When off, folder cover.jpg / folder.jpg takes priority over embedded art",
        )
        preferEmbeddedCoverProp = preferEmbedded
        preferEmbedded.onChange { enabled ->
            controller.updateSettings(rescanAfter = false) {
                it.copy(preferEmbeddedCover = enabled)
            }
        }

        val sidecarLrc by switch(
            key = "read_sidecar_lyrics",
            title = "Load sidecar .lrc lyrics",
            default = defaults.readSidecarLyrics,
            summary = "Read matching .lrc files stored alongside audio tracks",
        )
        readSidecarLyricsProp = sidecarLrc
        sidecarLrc.onChange { enabled ->
            controller.updateSettings(rescanAfter = false) {
                it.copy(readSidecarLyrics = enabled)
            }
        }

        val flatFolders by switch(
            key = "flat_folder_view",
            title = "Flat folder view",
            default = defaults.flatFolderView,
            summary = "List every folder with songs directly instead of a nested folder tree",
        )
        flatFolderViewProp = flatFolders
        flatFolders.onChange { enabled ->
            controller.updateSettings(rescanAfter = false) {
                it.copy(flatFolderView = enabled)
            }
        }
    }

    return OfflineSettingsHandles(
        migrateLegacySettings = {
            if (OfflineMetadataNormalizer.isLegacyDefaultDelimiters(artistDelimitersProp.value)) {
                isMigratingSettings = true
                try {
                    artistDelimitersProp.set(defaults.artistDelimiters)
                } finally {
                    isMigratingSettings = false
                }
            }
        },
        readSnapshot = {
            OfflineSettings(
                minDurationSeconds = minDurationProp.value,
                excludedKeywords = excludedKeywordsProp.value,
                ignoreNomedia = ignoreNomediaProp.value,
                artistDelimiters = artistDelimitersProp.value,
                artistExclusions = artistExclusionsProp.value,
                cleanTitles = cleanTitlesProp.value,
                fetchArtistImages = fetchArtistImagesProp.value,
                preferAlbumArtist = preferAlbumArtistProp.value,
                preferEmbeddedCover = preferEmbeddedCoverProp.value,
                readSidecarLyrics = readSidecarLyricsProp.value,
                flatFolderView = flatFolderViewProp.value,
            )
        },
    )
}
