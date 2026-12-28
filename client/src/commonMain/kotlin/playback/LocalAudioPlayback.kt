package dev.brahmkshatriya.echo.app.playback

private val SUPPORTED_LOCAL_AUDIO_EXTENSIONS: Set<String> = setOf(
    "mp3", "flac", "ogg", "oga", "opus", "m4a", "m4b", "mp4", "aac", "alac",
    "wav", "aif", "aiff", "aifc", "webm", "mka", "wma", "wv", "ape", "dsf",
    "dff", "mpc", "mkv",
)

private val DIRECT_AUDIO_STREAM_EXTENSIONS: Set<String> =
    SUPPORTED_LOCAL_AUDIO_EXTENSIONS + setOf("m3u8", "mpd")

private val LEADING_TRACK_NUMBER_REGEX = Regex("""^(\d{1,3})\s*[-._)]\s*(.+)$""")

data class LocalAudioFile(
    val uri: String,
    val fileName: String,
    val mimeType: String? = null,
    val title: String? = null,
    val artist: String = "",
    val album: String = "",
    val artworkUri: String? = null,
    val durationMs: Long? = null,
)

fun isPlayableAudioFile(fileName: String, mimeType: String? = null): Boolean {
    val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    if (normalizedMime.startsWith("audio/")) return true
    if (normalizedMime == "application/ogg" || normalizedMime == "application/x-ogg") return true
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return ext in SUPPORTED_LOCAL_AUDIO_EXTENSIONS
}

fun isDirectAudioStreamUrl(url: String): Boolean {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
        return false
    }
    val fileName = urlPathFileName(url) ?: return false
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return ext in DIRECT_AUDIO_STREAM_EXTENSIONS
}

fun guessAudioMimeType(fileName: String): String? =
    when (fileName.substringAfterLast('.', "").lowercase()) {
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "ogg", "oga" -> "audio/ogg"
        "opus" -> "audio/opus"
        "m4a", "m4b", "mp4", "alac" -> "audio/mp4"
        "aac" -> "audio/aac"
        "wav" -> "audio/wav"
        "aif", "aiff", "aifc" -> "audio/aiff"
        "webm" -> "audio/webm"
        "mka", "mkv" -> "audio/x-matroska"
        "wma" -> "audio/x-ms-wma"
        "wv" -> "audio/x-wavpack"
        "ape" -> "audio/x-ape"
        "m3u8" -> "application/x-mpegurl"
        "mpd" -> "application/dash+xml"
        else -> null
    }

fun deriveTitleFromFileName(fileName: String): String {
    val baseName = fileName.substringAfterLast('/').substringAfterLast('\\')
    val withoutExt = baseName.substringBeforeLast('.').ifBlank { baseName }
    val cleaned = withoutExt.replace('_', ' ').trim()
    val match = LEADING_TRACK_NUMBER_REGEX.matchEntire(cleaned)
    val stripped = match?.groupValues?.getOrNull(2)?.trim().takeUnless { it.isNullOrBlank() } ?: cleaned
    return stripped.ifBlank { baseName.ifBlank { "Audio" } }
}

fun PlayerSession.playLocalAudioFiles(
    files: List<LocalAudioFile>,
    queueId: String = "local-files",
    multiTitle: String = "Local Files",
): Boolean {
    val playable = files.mapNotNull { file ->
        val uri = file.uri.trim().takeIf(String::isNotEmpty) ?: return@mapNotNull null
        PlayableMedia(
            id = "$queueId:$uri",
            uri = uri,
            title = file.title?.takeIf(String::isNotBlank) ?: deriveTitleFromFileName(file.fileName),
            artist = file.artist,
            album = file.album,
            artworkUri = file.artworkUri,
            durationMs = file.durationMs,
            mimeType = file.mimeType ?: guessAudioMimeType(file.fileName),
            isStreamResolved = true,
        )
    }
    if (playable.isEmpty()) return false
    val queueTitle = if (playable.size == 1) playable.first().title else multiTitle
    replaceQueue(
        seeds = listOf(QueueSeed(id = queueId, title = queueTitle, items = playable)),
        startPlaying = true,
    )
    return true
}

internal fun urlPathFileName(url: String): String? {
    val clean = url.substringBefore('?').substringBefore('#')
    val afterScheme = clean.substringAfter("://", "")
    val path = afterScheme.substringAfter('/', "")
    return path.substringAfterLast('/').takeIf { it.isNotBlank() }
}
