package dev.brahmkshatriya.echo.offline

import dev.brahmkshatriya.echo.models.Chapter
import dev.brahmkshatriya.echo.models.PartialDate
import dev.brahmkshatriya.echo.models.ReplayGain
import dev.brahmkshatriya.echo.offline.audio.EchoOriginMetadata
import dev.brahmkshatriya.echo.offline.scanner.OfflineMetadataNormalizer
import kotlinx.serialization.Serializable

const val LIKED_PLAYLIST_ID: String = "offline-liked"

@Serializable
data class OfflineSettings(
    val minDurationSeconds: Int = 15,
    val excludedFolders: Set<String> = emptySet(),
    val excludedKeywords: String = "",
    val ignoreNomedia: Boolean = true,
    val artistDelimiters: String = OfflineMetadataNormalizer.DEFAULT_ARTIST_DELIMITERS,
    val artistExclusions: String = "",
    val cleanTitles: Boolean = true,
    val fetchArtistImages: Boolean = true,
    val fetchAlbumTrackCovers: Boolean = true,
    val preferAlbumArtist: Boolean = true,
    val preferEmbeddedCover: Boolean = true,
    val readSidecarLyrics: Boolean = true,
    val flatFolderView: Boolean = false,
    val importM3uPlaylists: Boolean = true,
)

@Serializable
data class MusicRoot(
    val id: String,
    val label: String,
    val uri: String,
    val enabled: Boolean = true,
    val needsPermission: Boolean = false,
    val addedAtMs: Long = 0L,
    val lastScannedAtMs: Long = 0L,
    val persistentToken: String? = null,
)

data class OfflineScanState(
    val isScanning: Boolean = false,
    val discoveredFiles: Int = 0,
    val scannedFiles: Int = 0,
    val totalFiles: Int = 0,
    val indexedTracks: Int = 0,
    val currentRootLabel: String? = null,
    val currentFileName: String? = null,
    val lastCompletedAtMs: Long = 0L,
    val lastError: String? = null,
)

@Serializable
data class IndexedTrack(
    val id: String,
    val rootId: String,
    val relativePath: String,
    val folderPath: String,
    val playUri: String,
    val fileSize: Long,
    val mtimeMs: Long,
    val title: String,
    val sortTitle: String,
    val albumId: String?,
    val albumTitle: String?,
    val artistNames: String,
    val artists: List<IndexedArtistRef>,
    val albumArtists: List<IndexedArtistRef>,
    val genres: List<String>,
    val trackNumber: Int?,
    val discNumber: Int?,
    val year: Int?,
    val releaseDate: PartialDate?,
    val durationMs: Long?,
    val bitrateKbps: Int?,
    val sampleRateHz: Int?,
    val bitDepth: Int?,
    val codec: String?,
    val mimeType: String?,
    val coverKey: String?,
    val folderCoverUri: String?,
    val hasEmbeddedLyrics: Boolean,
    val sidecarLrcPath: String?,
    val sidecarLrcUri: String?,
    val replayGain: ReplayGain?,
    val chapters: List<Chapter>,
    val origin: EchoOriginMetadata?,
    val addedAtMs: Long,
    val searchText: String,
    val parserVersion: Int = 0,
)

@Serializable
data class IndexedArtistRef(
    val id: String,
    val name: String,
)

@Serializable
data class IndexedAlbum(
    val id: String,
    val title: String,
    val sortTitle: String,
    val artistNames: String,
    val artists: List<IndexedArtistRef>,
    val year: Int?,
    val trackCount: Int,
    val durationMs: Long,
    val coverKey: String?,
    val folderCoverUri: String?,
    val addedAtMs: Long,
    val searchText: String,
    val coverRootId: String? = null,
)

@Serializable
data class IndexedArtist(
    val id: String,
    val name: String,
    val sortName: String,
    val trackCount: Int,
    val albumCount: Int,
    val coverKey: String?,
    val folderCoverUri: String?,
    val searchText: String,
    val coverRootId: String? = null,
)

@Serializable
data class CachedArtistImage(
    val artistId: String,
    val artistName: String,
    val imageUrl: String?,
    val coverKey: String?,
    val fetchedAtMs: Long,
)

@Serializable
data class CachedOnlineCover(
    val targetKey: String,
    val imageUrl: String?,
    val coverKey: String?,
    val fetchedAtMs: Long,
)

@Serializable
data class ExternalPlaylistSource(
    val rootId: String,
    val relativePath: String,
    val uri: String,
    val format: String,
    val mtimeMs: Long,
    val fileSize: Long,
)

@Serializable
data class IndexedPlaylist(
    val id: String,
    val title: String,
    val description: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val trackIds: List<String>,
    val externalSource: ExternalPlaylistSource? = null,
) {
    val isExternal: Boolean
        get() = externalSource != null
}

data class IndexedGenreSummary(
    val name: String,
    val trackCount: Int,
)

data class IndexedOriginSummary(
    val extensionId: String,
    val extensionName: String,
    val trackCount: Int,
)

data class OfflineFolderEntry(
    val folderPath: String,
    val displayName: String,
    val subfolderCount: Int,
    val trackCount: Int,
    val sampleCoverKey: String?,
    val sampleFolderCoverUri: String?,
    val sampleRootId: String? = null,
)

internal fun extractWebFsaaRootId(uri: String?): String? {
    if (uri == null || !uri.startsWith("web-fsaa://")) return null
    return uri.removePrefix("web-fsaa://").substringBefore('/').takeIf { it.isNotEmpty() }
}

internal fun normalizeSortKey(raw: String): String {
    val trimmed = raw.trim().lowercase()
    return when {
        trimmed.startsWith("the ") && trimmed.length > 4 -> trimmed.substring(4)
        trimmed.startsWith("a ") && trimmed.length > 2 -> trimmed.substring(2)
        trimmed.startsWith("an ") && trimmed.length > 3 -> trimmed.substring(3)
        else -> trimmed
    }
}
