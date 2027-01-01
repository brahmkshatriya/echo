package dev.brahmkshatriya.echo.offline.audio

import dev.brahmkshatriya.echo.offline.IndexedTrack
import dev.brahmkshatriya.echo.offline.MusicRoot
import dev.brahmkshatriya.echo.offline.OfflineLibraryController
import dev.brahmkshatriya.echo.offline.source.normalizeRelativePath

internal data class ParsedM3uEntry(
    val rawLocation: String,
    val durationSeconds: Int? = null,
    val displayTitle: String? = null,
)

internal data class ParsedM3uPlaylist(
    val title: String? = null,
    val isExtended: Boolean = false,
    val entries: List<ParsedM3uEntry> = emptyList(),
    val skippedRemoteCount: Int = 0,
)

/**
 * Pure-Kotlin M3U / M3U8 playlist parser and multi-tier local track resolver supporting
 * relative paths, Windows backslashes, `file://` URIs, absolute Android/desktop paths,
 * and Android SAF roots where host URIs do not mirror POSIX filesystem paths.
 */
internal object M3uPlaylistParser {
    private const val UTF8_BOM = '\uFEFF'
    private val REMOTE_SCHEMES = setOf("http", "https", "rtsp", "rtmp", "mms", "mmsh", "ftp", "ftps")

    fun parse(rawText: String?): ParsedM3uPlaylist {
        if (rawText.isNullOrBlank()) return ParsedM3uPlaylist()
        val text = if (rawText.startsWith(UTF8_BOM)) rawText.substring(1) else rawText
        var isExtended = false
        var title: String? = null
        var pendingDuration: Int? = null
        var pendingTitle: String? = null
        var skippedRemote = 0
        val entries = mutableListOf<ParsedM3uEntry>()

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith('#')) {
                when {
                    line.startsWith("#EXTM3U", ignoreCase = true) -> isExtended = true
                    line.startsWith("#PLAYLIST:", ignoreCase = true) -> {
                        val candidate = line.substring("#PLAYLIST:".length).trim()
                        if (candidate.isNotEmpty()) title = candidate
                    }
                    line.startsWith("#EXTINF:", ignoreCase = true) -> {
                        val [dur, label] = parseExtInf(line.substring("#EXTINF:".length))
                        pendingDuration = dur
                        pendingTitle = label
                    }
                }
                continue
            }
            if (isRemoteStreamLocation(line)) {
                skippedRemote++
                pendingDuration = null
                pendingTitle = null
                continue
            }
            entries += ParsedM3uEntry(
                rawLocation = line,
                durationSeconds = pendingDuration,
                displayTitle = pendingTitle,
            )
            pendingDuration = null
            pendingTitle = null
        }

        return ParsedM3uPlaylist(
            title = title,
            isExtended = isExtended,
            entries = entries,
            skippedRemoteCount = skippedRemote,
        )
    }

    private fun parseExtInf(payload: String): Pair<Int?, String?> {
        val comma = payload.indexOf(',')
        val durPart = (if (comma >= 0) payload.substring(0, comma) else payload)
            .trim()
            .substringBefore(' ')
            .substringBefore('\t')
        val duration = durPart.toDoubleOrNull()?.toInt()?.takeIf { it >= 0 }
        val displayTitle = if (comma >= 0) {
            payload.substring(comma + 1).trim().takeIf(String::isNotEmpty)
        } else {
            null
        }
        return duration to displayTitle
    }

    private fun isRemoteStreamLocation(location: String): Boolean {
        val sep = location.indexOf("://")
        if (sep < 2) return false
        val scheme = location.substring(0, sep).lowercase()
        return scheme in REMOTE_SCHEMES
    }
}

internal class M3uTrackResolver(
    tracks: Collection<IndexedTrack>,
    rootsById: Map<String, MusicRoot>,
) {
    private val byRootRelExact = HashMap<Pair<String, String>, IndexedTrack>(tracks.size * 2)
    private val byRootRelLower = HashMap<Pair<String, String>, IndexedTrack>(tracks.size * 2)
    private val byRelLower = HashMap<String, MutableList<IndexedTrack>>(tracks.size * 2)
    private val byRootLabelRelLower = HashMap<String, MutableList<IndexedTrack>>(tracks.size * 2)
    private val byPlayUri = HashMap<String, IndexedTrack>(tracks.size * 2)
    private val byDecodedPathLower = HashMap<String, IndexedTrack>(tracks.size * 2)
    private val byParentAndFileLower = HashMap<String, MutableList<IndexedTrack>>(tracks.size * 2)
    private val byFileNameLower = HashMap<String, MutableList<IndexedTrack>>(tracks.size * 2)
    private val rootPrefixes: List<Pair<String, String>>

    init {
        val prefixList = mutableListOf<Pair<String, String>>()
        for ([rootId, root] in rootsById) {
            val decodedRoot = decodePossibleRootPath(root.uri)
            if (decodedRoot != null) {
                prefixList += decodedRoot.lowercase().trimEnd('/') to rootId
            }
        }
        rootPrefixes = prefixList.sortedByDescending { it.first.length }

        for (track in tracks) {
            val rel = normalizeRelativePath(track.relativePath)
            val relLower = rel.lowercase()
            byRootRelExact[track.rootId to rel] = track
            byRootRelLower[track.rootId to relLower] = track
            byRelLower.getOrPut(relLower) { mutableListOf() } += track
            byPlayUri[track.playUri] = track
            OfflineLibraryController.decodeLocalFileUriPath(track.playUri)?.let { decoded ->
                byDecodedPathLower[decoded.lowercase()] = track
            }
            val rootLabel = rootsById[track.rootId]?.label?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
            if (rootLabel != null) {
                byRootLabelRelLower.getOrPut("$rootLabel/$relLower") { mutableListOf() } += track
            }
            val fileName = relLower.substringAfterLast('/')
            if (fileName.isNotEmpty()) {
                byFileNameLower.getOrPut(fileName) { mutableListOf() } += track
                val parent = relLower.substringBeforeLast('/', "").substringAfterLast('/')
                if (parent.isNotEmpty()) {
                    byParentAndFileLower.getOrPut("$parent/$fileName") { mutableListOf() } += track
                } else if (rootLabel != null) {
                    byParentAndFileLower.getOrPut("$rootLabel/$fileName") { mutableListOf() } += track
                }
            }
        }
    }

    fun resolveTrackIds(
        parsed: ParsedM3uPlaylist,
        playlistRootId: String,
        playlistParentDir: String,
    ): List<String> {
        if (parsed.entries.isEmpty()) return emptyList()
        val resolved = ArrayList<String>(parsed.entries.size)
        for ((rawLocation) in parsed.entries) {
            val track = resolveEntry(rawLocation, playlistRootId, playlistParentDir)
            if (track != null) {
                resolved += track.id
            }
        }
        return resolved
    }

    fun resolveEntry(
        rawLocation: String,
        playlistRootId: String,
        playlistParentDir: String,
    ): IndexedTrack? {
        val trimmed = rawLocation.trim()
        if (trimmed.isEmpty()) return null
        byPlayUri[trimmed]?.let { return it }

        if (trimmed.startsWith("file://", ignoreCase = true)) {
            val decoded = OfflineLibraryController.decodeLocalFileUriPath(trimmed)
                ?: decodeLooseFileUri(trimmed)
                ?: return null
            return matchNormalizedPath(decoded, isAbsolute = true, playlistRootId, playlistParentDir)
        }

        val slash = trimmed.replace('\\', '/')
        val isAbsolute = isAbsolutePath(slash)
        matchNormalizedPath(slash, isAbsolute, playlistRootId, playlistParentDir)?.let { return it }

        if ('%' in slash) {
            val decoded = percentDecodeUtf8(slash)
            if (decoded != slash) {
                return matchNormalizedPath(decoded, isAbsolutePath(decoded), playlistRootId, playlistParentDir)
            }
        }
        return null
    }

    private fun matchNormalizedPath(
        path: String,
        isAbsolute: Boolean,
        playlistRootId: String,
        playlistParentDir: String,
    ): IndexedTrack? {
        val collapsed = if (isAbsolute) {
            matchAbsoluteDirect(path, playlistRootId)?.let { return it }
            collapsePathSegments(stripRootPrefix(path))
        } else {
            matchRelativeDirect(path, playlistRootId, playlistParentDir)?.let { return it }
            collapsePathSegments(path)
        }
        if (collapsed.isEmpty()) return null

        matchBySuffix(collapsed, playlistRootId)?.let { return it }
        return matchByNameFallback(collapsed, playlistRootId)
    }

    private fun matchRelativeDirect(
        relPath: String,
        playlistRootId: String,
        playlistParentDir: String,
    ): IndexedTrack? {
        val joined = if (playlistParentDir.isBlank()) relPath else "$playlistParentDir/$relPath"
        val resolvedSegments = collapseRelativeWithinRoot(joined)
        if (resolvedSegments != null && resolvedSegments.isNotEmpty()) {
            val joinedRel = resolvedSegments.joinToString("/")
            byRootRelExact[playlistRootId to joinedRel]?.let { return it }
            byRootRelLower[playlistRootId to joinedRel.lowercase()]?.let { return it }
        }

        val rootRel = collapseRelativeWithinRoot(relPath)?.joinToString("/").orEmpty()
        if (rootRel.isNotEmpty()) {
            byRootRelExact[playlistRootId to rootRel]?.let { return it }
            byRootRelLower[playlistRootId to rootRel.lowercase()]?.let { return it }
            pickPreferred(byRelLower[rootRel.lowercase()], playlistRootId)?.let { return it }
        }
        return null
    }

    private fun matchAbsoluteDirect(absPath: String, playlistRootId: String): IndexedTrack? {
        val normalized = normalizeAbsolutePath(absPath)
        val lower = normalized.lowercase()
        byDecodedPathLower[lower]?.let { return it }

        for ([prefix, rootId] in rootPrefixes) {
            if (lower.startsWith("$prefix/")) {
                val rel = normalized.substring(prefix.length + 1)
                byRootRelExact[rootId to rel]?.let { return it }
                byRootRelLower[rootId to rel.lowercase()]?.let { return it }
            }
        }
        // Also try matching root label prefix on portable paths like /storage/emulated/0/Music/a/b.mp3
        val segments = collapsePathSegments(stripRootPrefix(normalized))
        if (segments.size >= 2) {
            matchBySuffix(segments, playlistRootId)?.let { return it }
        }
        return null
    }

    private fun matchBySuffix(segments: List<String>, playlistRootId: String): IndexedTrack? {
        val maxDepth = segments.size.coerceAtMost(MAX_SUFFIX_SEGMENTS)
        for (len in maxDepth downTo 2) {
            val suffix = segments.subList(segments.size - len, segments.size).joinToString("/").lowercase()
            byRootRelLower[playlistRootId to suffix]?.let { return it }
            pickPreferred(byRelLower[suffix], playlistRootId)?.let { return it }
            pickPreferred(byRootLabelRelLower[suffix], playlistRootId)?.let { return it }
        }
        if (segments.size == 1) {
            byRootRelLower[playlistRootId to segments[0].lowercase()]?.let { return it }
        }
        return null
    }

    private fun matchByNameFallback(segments: List<String>, playlistRootId: String): IndexedTrack? {
        val fileName = segments.last().lowercase()
        if (segments.size >= 2) {
            val parentAndFile = "${segments[segments.size - 2].lowercase()}/$fileName"
            pickPreferred(byParentAndFileLower[parentAndFile], playlistRootId)?.let { return it }
        }
        val sameFile = byFileNameLower[fileName] ?: return null
        return if (sameFile.size == 1) sameFile[0] else null
    }

    private fun pickPreferred(candidates: List<IndexedTrack>?, playlistRootId: String): IndexedTrack? {
        if (candidates.isNullOrEmpty()) return null
        if (candidates.size == 1) return candidates[0]
        val inSameRoot = candidates.filter { it.rootId == playlistRootId }
        return if (inSameRoot.size == 1) inSameRoot[0] else null
    }

    private fun decodePossibleRootPath(uri: String): String? {
        OfflineLibraryController.decodeLocalFileUriPath(uri)?.let { return normalizeAbsolutePath(it) }
        val slash = uri.replace('\\', '/')
        return if (isAbsolutePath(slash)) normalizeAbsolutePath(slash) else null
    }

    private fun normalizeAbsolutePath(path: String): String {
        val slash = path.replace('\\', '/').trimEnd('/')
        if (slash.length >= 2 && isAsciiLetter(slash[0]) && slash[1] == ':') {
            val drive = slash.substring(0, 2)
            val collapsed = collapsePathSegments(slash.substring(2))
            return if (collapsed.isEmpty()) "$drive/" else "$drive/${collapsed.joinToString("/")}"
        }
        val collapsed = collapsePathSegments(slash)
        return "/${collapsed.joinToString("/")}"
    }

    private fun stripRootPrefix(path: String): String {
        val slash = path.replace('\\', '/')
        return if (slash.length >= 2 && isAsciiLetter(slash[0]) && slash[1] == ':') {
            slash.substring(2).trimStart('/')
        } else {
            slash.trimStart('/')
        }
    }

    private fun collapseRelativeWithinRoot(path: String): List<String>? {
        val out = ArrayList<String>()
        for (segment in path.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> continue
                segment == ".." -> {
                    if (out.isEmpty()) return null
                    out.removeAt(out.lastIndex)
                }
                else -> out += segment
            }
        }
        return out
    }

    private fun collapsePathSegments(path: String): List<String> {
        val out = ArrayList<String>()
        for (segment in path.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> continue
                segment == ".." -> if (out.isNotEmpty()) out.removeAt(out.lastIndex)
                else -> out += segment
            }
        }
        return out
    }

    private fun isAbsolutePath(slashPath: String): Boolean =
        slashPath.startsWith('/') ||
            (slashPath.length >= 3 && isAsciiLetter(slashPath[0]) && slashPath[1] == ':' && slashPath[2] == '/')

    private fun decodeLooseFileUri(uri: String): String? {
        val rest = uri.substring("file://".length)
        val decoded = percentDecodeUtf8(rest).replace('\\', '/')
        return decoded.trimEnd('/').takeIf { it.isNotEmpty() && '\u0000' !in it }
    }

    private fun percentDecodeUtf8(input: String): String {
        if ('%' !in input) return input
        val out = ArrayList<Byte>(input.length)
        var i = 0
        while (i < input.length) {
            if (input[i] == '%' && i + 2 < input.length) {
                val hi = hexDigit(input[i + 1])
                val lo = hexDigit(input[i + 2])
                if (hi >= 0 && lo >= 0) {
                    out += ((hi shl 4) or lo).toByte()
                    i += 3
                    continue
                }
            }
            val start = i
            i++
            while (i < input.length && input[i] != '%') i++
            for (b in input.encodeToByteArray(startIndex = start, endIndex = i)) {
                out += b
            }
        }
        return ByteArray(out.size) { out[it] }.decodeToString()
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private fun isAsciiLetter(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z'

    companion object {
        private const val MAX_SUFFIX_SEGMENTS = 8
    }
}
