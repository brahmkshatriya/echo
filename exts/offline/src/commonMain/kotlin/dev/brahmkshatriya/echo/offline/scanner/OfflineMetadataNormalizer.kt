package dev.brahmkshatriya.echo.offline.scanner

import dev.brahmkshatriya.echo.offline.IndexedArtistRef
import dev.brahmkshatriya.echo.offline.OfflineSettings
import dev.brahmkshatriya.echo.offline.audio.AudioMetadataParser

internal data class NormalizedTrackMetadata(
    val title: String,
    val artists: List<IndexedArtistRef>,
    val albumArtists: List<IndexedArtistRef>,
)

internal class CompiledNormalizerConfig(
    val delimiters: List<String>,
    val splitRegexes: List<Regex>,
    val exclusionsLowerSet: Set<String>,
    val sortedExclusions: List<String>,
)

/**
 * Pure-Kotlin multi-artist splitter and track title cleaner modeled after local music players
 * (Auxio, Symfonium, Poweramp, PixelPlayer).
 *
 * Handles:
 * - Multi-artist splitting on configurable delimiters (including commas, semicolons, slashes,
 *   ampersands, `feat.`/`ft.`/`featuring`, `x`/`×`, `with`, and `w/`/`w_`/`w-`) while protecting
 *   single-entity artist names (e.g. `AC/DC`, `Tyler, the Creator`, `Earth, Wind & Fire`,
 *   `Bob Marley & the Wailers`) both standalone and embedded inside collaboration strings.
 * - Extracting featured/collaborating artists from track titles (`(feat. X)`, `w/ X`, `w_ X`,
 *   `w- X`, `(with X)`).
 * - Parsing `Artist - Title` (and `Label - Artist - Title`) when artist tags are missing, or
 *   stripping redundant `Artist - ` prefixes when the artist tag already matches.
 * - Stripping download/video noise tags (`[Official Audio]`, `(Official Music Video)`, `[320kbps]`,
 *   leading track numbers, stray trailing underscores) while preserving musical editions such as
 *   `(Remix)`, `(VIP)`, `(Female Version)`, `(Acoustic)`, `(Live)`, or `(Single Version)`.
 */
internal object OfflineMetadataNormalizer {

    const val METADATA_PARSER_VERSION: Int = 4
    const val LEGACY_DEFAULT_ARTIST_DELIMITERS: String = ";,/,feat.,ft."
    const val LEGACY_V3_DEFAULT_ARTIST_DELIMITERS: String = "; , / & feat. ft. featuring x × with w/"
    const val DEFAULT_ARTIST_DELIMITERS: String = "; , / & feat. ft. featuring × w/"

    fun isLegacyDefaultDelimiters(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed == LEGACY_DEFAULT_ARTIST_DELIMITERS ||
            trimmed == LEGACY_V3_DEFAULT_ARTIST_DELIMITERS
    }

    private val AUDIO_EXT_REGEX = Regex(
        """\.(?:${AudioMetadataParser.SupportedAudioExtensions.joinToString("|") { Regex.escape(it) }})$""",
        RegexOption.IGNORE_CASE,
    )
    internal val PLACEHOLDER_ARTISTS = setOf(
        "<unknown>",
        "unknown artist",
        "unknown",
        "various",
        "n/a",
        "none",
    )
    private val TRACK_NUMBER_PREFIX_REGEX = Regex(
        """^\s*\d{1,2}(?:[-.]\d{1,2})?\s*(?:\.\s+|\s+[-–—]\s+)""",
    )
    private val DASH_SEPARATOR_REGEX = Regex("""\s+[-–—]\s+""")
    private val UNDERSCORE_WITH_REGEX = Regex("""\bw([_\-])\s+""", RegexOption.IGNORE_CASE)
    private val PAREN_ARTIST_FEATURE_REGEX = Regex(
        """[\(\[]\s*(?:feat\.?|ft\.?|featuring|with|w[/_\-])\s+([^)\]]+?)\s*[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val TITLE_PAREN_FEATURE_REGEX = Regex(
        """\s*[\(\[]\s*(?:feat\.?|ft\.?|featuring|w[/_\-])\s+([^)\]]+?)\s*[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val TITLE_INLINE_FEATURE_REGEX = Regex(
        """\s+(?:feat\.?|ft\.?|featuring|w[/_\-])\s+([^\(\[\)\]]+?)(?=\s+[-–—]\s+|\s*[\(\[]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val BRACKET_CONTENT_REGEX = Regex("""\s*([\(\[])\s*([^)\]]+?)\s*([\)\]])""")
    private val EMPTY_BRACKETS_REGEX = Regex("""\s*(?:\(\s*\)|\[\s*\])""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")
    private val TRAILING_UNDERSCORES_REGEX = Regex("""_+$""")
    private val LEADING_UNDERSCORES_REGEX = Regex("""^_+""")
    private val NAME_SUFFIX_COMMA_REGEX = Regex(""",\s*(?:Jr\.?|Sr\.?|Ph\.?D\.?|II|III|IV)\b""", RegexOption.IGNORE_CASE)

    private val NOISE_TOKEN_REGEX = Regex(
        """^(?:official|music|lyric|lyrics|audio|video|visualizer|visualiser|mv|m/v|clip|track|stream|""" +
            """hd|hq|4k|8k|uhd|320\s*kbps|256\s*kbps|192\s*kbps|128\s*kbps|kbps|flac|wav|mp3|lossless|""" +
            """free\s*download|download|out\s*now|premiere|ncs\s*release|monstercat\s*release|""" +
            """full\s*song|full\s*audio|full\s*video|topic|explicit|clean|version\s*audio|""" +
            """[0-9]{3,4}p|[\s/|\-·•+&]+)+$""",
        RegexOption.IGNORE_CASE,
    )

    private val EDITION_HINT_REGEX = Regex(
        """\b(?:remix|vip|edit|flip|bootleg|mashup|acoustic|live|instrumental|acapella|a\s*cappella|""" +
            """extended|radio|original|club|dub|mix|slowed|sped\s*up|nightcore|demo|remaster(?:ed)?|""" +
            """deluxe|version|unplugged|orchestral|reprise|interlude|intro|outro|pt\.?\s*\d+|part\s*\d+|""" +
            """session|cover|tribute|monstercat|unreleased)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val CHANNEL_LABEL_SUFFIXES = listOf(
        " audio",
        " records",
        " recordings",
        " music",
        " tv",
        " channel",
        " label",
        " uploads",
        " releases",
        " premiere",
        " collective",
        " network",
        " sounds",
    )

    /**
     * Built-in single-entity artist names that contain common split delimiters (`,`, `/`, `&`, `+`).
     * Sorted longest-first during masking so multi-part names win over shorter prefixes.
     */
    private val BUILT_IN_EXCLUSIONS: List<String> = listOf(
        "Crosby, Stills, Nash & Young",
        "Crosby, Stills & Nash",
        "Earth, Wind & Fire",
        "Emerson, Lake & Palmer",
        "Blood, Sweat & Tears",
        "Black Country, New Road",
        "Peter, Paul and Mary",
        "Peter, Paul & Mary",
        "Tyler, the Creator",
        "10,000 Maniacs",
        "Now, Now",
        "Bruce Springsteen & the E Street Band",
        "Bob Marley & the Wailers",
        "Tom Petty & the Heartbreakers",
        "Nick Cave & the Bad Seeds",
        "Smokey Robinson & the Miracles",
        "Gladys Knight & the Pips",
        "Daryl Hall & John Oates",
        "Florence + the Machine",
        "Florence & the Machine",
        "Sly & the Family Stone",
        "Kool & the Gang",
        "The Mamas & the Papas",
        "Hootie & the Blowfish",
        "Huey Lewis & the News",
        "Joan Jett & the Blackhearts",
        "Prince & the Revolution",
        "Echo & the Bunnymen",
        "Siouxsie & the Banshees",
        "Fitz & the Tantrums",
        "Edward Sharpe & the Magnetic Zeros",
        "Frankie Valli & the Four Seasons",
        "Gerry & the Pacemakers",
        "Martha & the Vandellas",
        "Simon & Garfunkel",
        "Above & Beyond",
        "Chase & Status",
        "Camo & Krooked",
        "Mumford & Sons",
        "Hall & Oates",
        "Guns N' Roses",
        "Iron & Wine",
        "She & Him",
        "Matt & Kim",
        "Angus & Julia Stone",
        "Brooks & Dunn",
        "Dan + Shay",
        "Aly & Fila",
        "Fred V & Grafix",
        "Ike & Tina Turner",
        "Sonny & Cher",
        "Womack & Womack",
        "Peaches & Herb",
        "Ashford & Simpson",
        "Captain & Tennille",
        "C+C Music Factory",
        "Vishal & Shekhar",
        "Salim & Sulaiman",
        "T&Sugah",
        "AC/DC",
        "K/DA",
        "M/A/R/R/S",
        "Love/Hate",
    )

    fun parseDelimiters(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (isLegacyDefaultDelimiters(trimmed)) {
            return DEFAULT_ARTIST_DELIMITERS.split(' ').filter { it.isNotEmpty() }
        }
        val tokens = when {
            '|' in trimmed -> trimmed.split('|')
            trimmed.any { it.isWhitespace() } -> trimmed.split(Regex("""\s+"""))
            else -> trimmed.split(',')
        }
        return tokens.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    fun parseExclusions(raw: String): Set<String> {
        val result = linkedSetOf<String>()
        for (entry in BUILT_IN_EXCLUSIONS) {
            result += entry.lowercase()
        }
        if (raw.isNotBlank()) {
            val parts = raw.split(';', '|', '\n')
            for (part in parts) {
                val clean = part.trim().lowercase()
                if (clean.isNotEmpty()) result += clean
            }
        }
        return result
    }

    fun compileConfig(settings: OfflineSettings): CompiledNormalizerConfig = compileConfig(
        delimiters = parseDelimiters(settings.artistDelimiters),
        exclusionsLower = parseExclusions(settings.artistExclusions),
    )

    fun compileConfig(
        delimiters: List<String>,
        exclusionsLower: Set<String>,
    ): CompiledNormalizerConfig = CompiledNormalizerConfig(
        delimiters = delimiters,
        splitRegexes = buildSplitRegexes(delimiters),
        exclusionsLowerSet = exclusionsLower,
        sortedExclusions = exclusionsLower.sortedByDescending { it.length },
    )

    fun resolveArtistRefs(
        rawValues: List<String>,
        delimiters: List<String>,
        exclusionsLower: Set<String>,
    ): List<IndexedArtistRef> = resolveArtistRefs(
        rawValues = rawValues,
        config = compileConfig(delimiters, exclusionsLower),
    )

    fun resolveArtistRefs(
        rawValues: List<String>,
        config: CompiledNormalizerConfig,
    ): List<IndexedArtistRef> {
        val seen = linkedMapOf<String, IndexedArtistRef>()
        for (raw in rawValues) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.lowercase() in PLACEHOLDER_ARTISTS) continue
            val parts = splitSingleArtistField(trimmed, config)
            for (part in parts) {
                val clean = sanitizeArtistName(part)
                if (clean.isEmpty() || clean.lowercase() in PLACEHOLDER_ARTISTS) continue
                val id = OfflineLibraryScanner.stableArtistId(clean)
                if (id !in seen) seen[id] = IndexedArtistRef(id = id, name = clean)
            }
        }
        return seen.values.toList()
    }

    fun normalizeTrack(
        rawTitle: String?,
        fileName: String,
        rawArtists: List<String>,
        rawAlbumArtists: List<String>,
        originArtistNames: List<String> = emptyList(),
        settings: OfflineSettings,
        delimiters: List<String>,
        exclusionsLower: Set<String>,
        titleFromFilename: Boolean = false,
    ): NormalizedTrackMetadata = normalizeTrack(
        rawTitle = rawTitle,
        fileName = fileName,
        rawArtists = rawArtists,
        rawAlbumArtists = rawAlbumArtists,
        originArtistNames = originArtistNames,
        settings = settings,
        config = compileConfig(delimiters, exclusionsLower),
        titleFromFilename = titleFromFilename,
    )

    fun normalizeTrack(
        rawTitle: String?,
        fileName: String,
        rawArtists: List<String>,
        rawAlbumArtists: List<String>,
        originArtistNames: List<String> = emptyList(),
        settings: OfflineSettings,
        config: CompiledNormalizerConfig,
        titleFromFilename: Boolean = false,
    ): NormalizedTrackMetadata {
        val baseArtists = resolveArtistRefs(rawArtists, config).toMutableList()
        if (baseArtists.isEmpty() && originArtistNames.isNotEmpty()) {
            baseArtists += resolveArtistRefs(originArtistNames, config)
        }
        val albumArtists = resolveArtistRefs(rawAlbumArtists, config)

        val trimmedTagTitle = rawTitle?.trim()?.takeIf { it.isNotEmpty() }
        val cameFromFileName = titleFromFilename || trimmedTagTitle == null
        val initialTitle = trimmedTagTitle ?: stripAudioExtension(fileName).trim().ifEmpty { fileName }

        if (!settings.cleanTitles) {
            return NormalizedTrackMetadata(
                title = initialTitle,
                artists = baseArtists,
                albumArtists = albumArtists,
            )
        }

        val cleaned = cleanTitleAndExtractArtists(
            rawTitle = initialTitle,
            cameFromFileName = cameFromFileName,
            existingArtists = baseArtists,
            config = config,
        )
        return NormalizedTrackMetadata(
            title = cleaned.title.ifBlank { initialTitle },
            artists = cleaned.artists,
            albumArtists = albumArtists,
        )
    }

    private data class CleanedTitleResult(
        val title: String,
        val artists: List<IndexedArtistRef>,
    )

    private data class ExtractedTitleFeatures(
        val title: String,
        val featuredNames: List<String>,
    )

    private fun cleanTitleAndExtractArtists(
        rawTitle: String,
        cameFromFileName: Boolean,
        existingArtists: List<IndexedArtistRef>,
        config: CompiledNormalizerConfig,
    ): CleanedTitleResult {
        var title = stripAudioExtension(rawTitle).trim()
        if (cameFromFileName && ' ' !in title && '_' in title) {
            title = title.replace(UNDERSCORE_WITH_REGEX, "w/ ").replace('_', ' ')
        }
        if (cameFromFileName || existingArtists.isEmpty()) {
            title = TRACK_NUMBER_PREFIX_REGEX.replaceFirst(title, "").trim()
        }
        title = stripNoiseBrackets(title)

        val artistsById = linkedMapOf<String, IndexedArtistRef>()
        existingArtists.forEach { artistsById[it.id] = it }

        if (artistsById.isEmpty()) {
            val split = splitArtistDashTitle(title)
            if (split != null) {
                val extracted = resolveArtistRefs(listOf(split.first), config)
                if (extracted.isNotEmpty()) {
                    extracted.forEach { ref -> if (ref.id !in artistsById) artistsById[ref.id] = ref }
                    title = split.second
                }
            }
        } else {
            title = stripRedundantArtistPrefix(title, artistsById.keys, config)
        }

        val extractedFeatures = extractFeaturedArtistsFromTitle(title)
        title = extractedFeatures.title
        if (extractedFeatures.featuredNames.isNotEmpty()) {
            resolveArtistRefs(extractedFeatures.featuredNames, config).forEach { ref ->
                if (ref.id !in artistsById) artistsById[ref.id] = ref
            }
        }

        title = polishTitle(title)
        return CleanedTitleResult(title = title, artists = artistsById.values.toList())
    }

    private fun splitArtistDashTitle(title: String): Pair<String, String>? {
        val parts = DASH_SEPARATOR_REGEX.split(title).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        if (parts.size == 2) {
            if (isPureEditionSuffix(parts[1])) return null
            return parts[0] to parts[1]
        }
        if (isPureEditionSuffix(parts.last())) {
            return parts.first() to parts.drop(1).joinToString(" - ")
        }
        if (parts.size == 3 && looksLikeChannelOrLabel(parts[0])) {
            return parts[1] to parts[2]
        }
        return parts.first() to parts.drop(1).joinToString(" - ")
    }

    private fun stripRedundantArtistPrefix(
        title: String,
        existingArtistIds: Set<String>,
        config: CompiledNormalizerConfig,
    ): String {
        val match = DASH_SEPARATOR_REGEX.find(title) ?: return title
        val prefix = title.substring(0, match.range.first).trim()
        val remainder = title.substring(match.range.last + 1).trim()
        if (prefix.isEmpty() || remainder.isEmpty() || isPureEditionSuffix(remainder)) return title
        val prefixArtists = resolveArtistRefs(listOf(prefix), config)
        if (prefixArtists.isEmpty()) return title
        return if (prefixArtists.all { it.id in existingArtistIds }) remainder else title
    }

    private fun extractFeaturedArtistsFromTitle(input: String): ExtractedTitleFeatures {
        var working = input
        val extracted = mutableListOf<String>()

        while (true) {
            val parenMatch = TITLE_PAREN_FEATURE_REGEX.find(working) ?: break
            val credit = parenMatch.groupValues[1].trim()
            if (credit.isNotEmpty()) extracted += credit
            working = working.removeRange(parenMatch.range).trim()
        }

        while (true) {
            val inlineMatch = TITLE_INLINE_FEATURE_REGEX.find(working) ?: break
            val credit = inlineMatch.groupValues[1].trim()
            if (credit.isNotEmpty()) extracted += credit
            working = working.removeRange(inlineMatch.range).trim()
        }

        return ExtractedTitleFeatures(title = working, featuredNames = extracted)
    }

    private fun stripNoiseBrackets(input: String): String =
        BRACKET_CONTENT_REGEX.replace(input) { match ->
            val inner = match.groupValues[2].trim()
            if (isNoiseBracketContent(inner)) "" else match.value
        }

    private fun isNoiseBracketContent(inner: String): Boolean {
        if (inner.isEmpty()) return true
        if (EDITION_HINT_REGEX.containsMatchIn(inner)) return false
        return NOISE_TOKEN_REGEX.matches(inner)
    }

    private fun isPureEditionSuffix(text: String): Boolean {
        val withoutBrackets = BRACKET_CONTENT_REGEX.replace(text, "").trim().lowercase()
        if (withoutBrackets.isEmpty()) return false
        val words = withoutBrackets.split(Regex("""\s+"""))
        return words.size <= 4 && EDITION_HINT_REGEX.containsMatchIn(withoutBrackets)
    }

    private fun looksLikeChannelOrLabel(candidate: String): Boolean {
        val lower = candidate.trim().lowercase()
        return CHANNEL_LABEL_SUFFIXES.any { lower.endsWith(it) }
    }

    private fun polishTitle(input: String): String {
        var result = EMPTY_BRACKETS_REGEX.replace(input, "")
        result = result.trim()
        result = TRAILING_UNDERSCORES_REGEX.replace(result, "")
        result = LEADING_UNDERSCORES_REGEX.replace(result, "")
        result = result.trim().trimEnd('-', '–', '—', '|').trimStart('-', '–', '—', '|').trim()
        result = MULTI_SPACE_REGEX.replace(result, " ")
        return result
    }

    private fun stripAudioExtension(input: String): String =
        AUDIO_EXT_REGEX.replace(input, "")

    private fun splitSingleArtistField(
        input: String,
        config: CompiledNormalizerConfig,
    ): List<String> {
        if (config.delimiters.isEmpty()) return listOf(input)
        val lowerWhole = input.lowercase()
        if (lowerWhole in config.exclusionsLowerSet) return listOf(input)

        val masks = mutableListOf<String>()
        var working = maskProtectedSpans(input, lowerWhole, config.sortedExclusions, masks)
        working = PAREN_ARTIST_FEATURE_REGEX.replace(working) { match ->
            " \uE002 ${match.groupValues[1]} "
        }

        var pieces = working.split("\uE002")
        for (regex in config.splitRegexes) {
            pieces = pieces.flatMap { segment -> segment.split(regex) }
        }
        return pieces
            .map { restoreMasks(it, masks).trim() }
            .filter { it.isNotEmpty() }
    }

    private fun maskProtectedSpans(
        input: String,
        initialLower: String,
        sortedExclusions: List<String>,
        masks: MutableList<String>,
    ): String {
        var working = input
        var workingLower = initialLower
        for (excluded in sortedExclusions) {
            if (excluded.length > working.length) continue
            if (excluded !in workingLower) continue
            val replaced = replaceCaseInsensitiveBoundary(working, workingLower, excluded, masks)
            if (replaced !== working) {
                working = replaced
                workingLower = working.lowercase()
            }
        }
        working = maskShortSlashCodes(working, masks)
        working = NAME_SUFFIX_COMMA_REGEX.replace(working) { match ->
            allocateMask(match.value, masks)
        }
        return working
    }

    /** Protects 1–2 char slash codes such as `AC/DC` or `A/B` without masking 3-char artist collabs (`BTS/Sia`). */
    private fun maskShortSlashCodes(text: String, masks: MutableList<String>): String {
        if ('/' !in text) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val slash = text.indexOf('/', i)
            if (slash < 0) {
                sb.append(text, i, text.length)
                break
            }
            var leftStart = slash
            while (leftStart > i && text[leftStart - 1].isLetterOrDigit()) leftStart--
            var rightEnd = slash + 1
            while (rightEnd < text.length && text[rightEnd].isLetterOrDigit()) rightEnd++
            val leftLen = slash - leftStart
            val rightLen = rightEnd - (slash + 1)
            val leftBoundaryOk = leftStart == 0 || !isWordChar(text[leftStart - 1])
            val rightBoundaryOk = rightEnd == text.length || !isWordChar(text[rightEnd])
            if (leftLen in 1..2 && rightLen in 1..2 && leftBoundaryOk && rightBoundaryOk) {
                sb.append(text, i, leftStart)
                sb.append(allocateMask(text.substring(leftStart, rightEnd), masks))
                i = rightEnd
            } else {
                sb.append(text, i, slash + 1)
                i = slash + 1
            }
        }
        return sb.toString()
    }

    private fun replaceCaseInsensitiveBoundary(
        text: String,
        lower: String,
        needleLower: String,
        masks: MutableList<String>,
    ): String {
        var searchFrom = 0
        var sb: StringBuilder? = null
        var copiedUpTo = 0

        while (searchFrom <= lower.length - needleLower.length) {
            val idx = lower.indexOf(needleLower, searchFrom)
            if (idx < 0) break
            val end = idx + needleLower.length
            val startOk = idx == 0 || !isWordChar(text[idx - 1])
            val endOk = end == text.length || !isWordChar(text[end])
            if (startOk && endOk) {
                val builder = sb ?: StringBuilder(text.length).also { sb = it }
                builder.append(text, copiedUpTo, idx)
                builder.append(allocateMask(text.substring(idx, end), masks))
                copiedUpTo = end
                searchFrom = end
            } else {
                searchFrom = idx + 1
            }
        }
        val builder = sb ?: return text
        builder.append(text, copiedUpTo, text.length)
        return builder.toString()
    }

    private fun allocateMask(original: String, masks: MutableList<String>): String {
        val idx = masks.size
        masks += original
        return "\uE000$idx\uE001"
    }

    private fun restoreMasks(text: String, masks: List<String>): String {
        if (masks.isEmpty() || '\uE000' !in text) return text
        var restored = text
        for (i in masks.indices.reversed()) {
            restored = restored.replace("\uE000$i\uE001", masks[i])
        }
        return restored
    }

    private fun buildSplitRegexes(delimiters: List<String>): List<Regex> {
        val ordered = delimiters.sortedByDescending { it.length }
        val result = mutableListOf<Regex>()
        var addedWithSlash = false
        for (delim in ordered) {
            when (delim.lowercase()) {
                ";" -> result += Regex("""\s*[;；]\s*""")
                "," -> result += Regex("""\s*[,，、]\s*""")
                "|" -> result += Regex("""\s*\|\s*""")
                "\\", "\\\\" -> result += Regex("""\s*\\+\s*""")
                "/" -> {
                    if (!addedWithSlash) {
                        result += Regex("""\s+w[/_\-]\s+""", RegexOption.IGNORE_CASE)
                        addedWithSlash = true
                    }
                    result += Regex("""\s*/\s*""")
                }
                "&" -> result += Regex("""\s+&\s+""")
                "+" -> result += Regex("""\s+\+\s+""")
                "w/", "w_", "w-" -> if (!addedWithSlash) {
                    result += Regex("""\s+w[/_\-]\s+""", RegexOption.IGNORE_CASE)
                    addedWithSlash = true
                }
                "feat.", "feat" -> result += Regex("""\s+feat\.?\s+""", RegexOption.IGNORE_CASE)
                "ft.", "ft" -> result += Regex("""\s+ft\.?\s+""", RegexOption.IGNORE_CASE)
                "vs.", "vs" -> result += Regex("""\s+vs\.?\s+""", RegexOption.IGNORE_CASE)
                "prod.", "prod" -> result += Regex("""\s+prod\.?(?:\s+by)?\s+""", RegexOption.IGNORE_CASE)
                "x" -> result += Regex("""\s+x\s+""", RegexOption.IGNORE_CASE)
                "×" -> result += Regex("""\s+×\s+""")
                else -> {
                    val escaped = Regex.escape(delim)
                    if (delim.all { it.isLetter() || it == '.' }) {
                        result += Regex("""\s+$escaped\s+""", RegexOption.IGNORE_CASE)
                    } else {
                        result += Regex("""\s*$escaped\s*""", RegexOption.IGNORE_CASE)
                    }
                }
            }
        }
        return result
    }

    private fun sanitizeArtistName(raw: String): String {
        var clean = raw.trim()
        if (clean.isEmpty()) return ""
        if (clean.startsWith('(') && ')' !in clean) clean = clean.removePrefix("(").trim()
        if (clean.endsWith(')') && '(' !in clean) clean = clean.removeSuffix(")").trim()
        if (clean.startsWith('[') && ']' !in clean) clean = clean.removePrefix("[").trim()
        if (clean.endsWith(']') && '[' !in clean) clean = clean.removeSuffix("]").trim()
        clean = TRAILING_UNDERSCORES_REGEX.replace(clean, "").trim()
        return MULTI_SPACE_REGEX.replace(clean, " ")
    }

    private fun isWordChar(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_'
}
