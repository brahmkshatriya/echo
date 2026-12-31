package dev.brahmkshatriya.echo.models

import kotlinx.serialization.Serializable

/**
 * Host platform capabilities reported by [EchoFiles.capabilities][dev.brahmkshatriya.echo.dsl.EchoFiles.capabilities].
 * See [EchoFiles][dev.brahmkshatriya.echo.dsl.EchoFiles] for a usage example.
 *
 * @property available Whether the host provides local file access to this extension.
 * @property supportsDirectPaths Whether raw filesystem paths can be added via `addFolderPath`.
 * @property supportsFolderPicker Whether the host provides an interactive OS folder picker (`pickFolder`).
 * @property supportsWatching Whether the host supports filesystem change watching (`setWatchedRoots` / `pollWatchChanges`).
 * @see dev.brahmkshatriya.echo.dsl.EchoFiles
 */
@Serializable
public data class EchoFilesCapabilities(
    public val available: Boolean = false,
    public val supportsDirectPaths: Boolean = false,
    public val supportsFolderPicker: Boolean = false,
    public val supportsWatching: Boolean = false,
)

/**
 * User-authorized local folder root managed by [dev.brahmkshatriya.echo.dsl.EchoFiles].
 *
 * @property id Stable root identifier assigned by the host.
 * @property label Human-readable folder label shown in UI.
 * @property uri Platform folder path or URI (e.g., POSIX path or Android SAF tree URI).
 * @property persistentToken Optional OS bookmark/permission token persisted across restarts.
 */
@Serializable
public data class EchoFileRoot(
    public val id: String,
    public val label: String,
    public val uri: String,
    public val persistentToken: String? = null,
)

/**
 * Single discovered file entry returned during a folder scan.
 *
 * @property rootId Owning [EchoFileRoot.id].
 * @property relativePath Root-relative POSIX path (`/`-separated).
 * @property name File basename including extension.
 * @property playUri Playable/readable URI understood by the host player and `EchoFiles` read APIs.
 * @property sizeBytes File size in bytes.
 * @property lastModifiedMs Last-modified timestamp in epoch milliseconds.
 * @property mimeType Optional MIME type hint detected by the host.
 */
@Serializable
public data class EchoFileEntry(
    public val rootId: String,
    public val relativePath: String,
    public val name: String,
    public val playUri: String,
    public val sizeBytes: Long,
    public val lastModifiedMs: Long,
    public val mimeType: String? = null,
)

/**
 * Incremental batch of files discovered during an active folder scan session.
 *
 * @property sessionId Scan session identifier returned by `startScan`.
 * @property files Audio/media files discovered in this chunk.
 * @property coverFiles Matching cover artwork files discovered in this chunk.
 * @property lyricFiles Matching lyric sidecar files discovered in this chunk.
 * @property discoveredCount Cumulative number of matched files discovered so far in this session.
 * @property done `true` once the scan session has completed or terminated with [rootError].
 * @property rootError Optional error message if the root could not be read.
 */
@Serializable
public data class EchoFileScanChunk(
    public val sessionId: String,
    public val files: List<EchoFileEntry> = emptyList(),
    public val coverFiles: List<EchoFileEntry> = emptyList(),
    public val lyricFiles: List<EchoFileEntry> = emptyList(),
    public val discoveredCount: Int = 0,
    public val done: Boolean = false,
    public val rootError: String? = null,
)

/**
 * Head and tail byte slices read from a local audio file for tag/duration parsing without copying
 * the full media file into Wasm memory.
 *
 * @property head Leading bytes read from offset `0`.
 * @property tail Trailing bytes read starting at [tailOffset].
 * @property tailOffset Byte offset in the file where [tail] starts.
 * @property fileSize Total file size in bytes.
 * @property oggHeaderBytes Optional Ogg header packet bytes when `parseOggGranule = true`.
 * @property oggTailGranule Optional last Ogg granule position parsed from the tail when `parseOggGranule = true`.
 */
@Serializable
public data class EchoFileSliceResult(
    public val head: ByteArray = ByteArray(0),
    public val tail: ByteArray = ByteArray(0),
    public val tailOffset: Long = 0L,
    public val fileSize: Long = 0L,
    public val oggHeaderBytes: ByteArray? = null,
    public val oggTailGranule: Long? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is EchoFileSliceResult &&
                head.contentEquals(other.head) &&
                tail.contentEquals(other.tail) &&
                tailOffset == other.tailOffset &&
                fileSize == other.fileSize &&
                nullableBytesEquals(oggHeaderBytes, other.oggHeaderBytes) &&
                oggTailGranule == other.oggTailGranule
            )

    override fun hashCode(): Int {
        var result = head.contentHashCode()
        result = 31 * result + tail.contentHashCode()
        result = 31 * result + tailOffset.hashCode()
        result = 31 * result + fileSize.hashCode()
        result = 31 * result + (oggHeaderBytes?.contentHashCode() ?: 0)
        result = 31 * result + oggTailGranule.hashCode()
        return result
    }
}

private fun nullableBytesEquals(a: ByteArray?, b: ByteArray?): Boolean = when {
    a === b -> true
    a == null || b == null -> false
    else -> a.contentEquals(b)
}
