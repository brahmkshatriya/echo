package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.manifest.EchoManifest
import dev.brahmkshatriya.echo.sandbox.resolveHttpRelativeUrl

private val VersionTokenRegex = Regex(
    """(?:^|[^0-9A-Za-z])v?(\d+(?:\.\d+)+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?)""",
    RegexOption.IGNORE_CASE,
)

private val ShortcodeRepoRegex = Regex("""^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)*$""")
private val ShortenerCodeRegex = Regex("""^[A-Za-z0-9_-]+$""")

internal fun String.isHttpUrl(): Boolean =
    startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)

internal fun urlFileName(url: String): String =
    url.substringBefore('#').substringBefore('?').substringAfterLast('/')

internal fun resolveRelativeUrl(baseUrl: String, location: String): String? =
    resolveHttpRelativeUrl(baseUrl, location)

/**
 * Normalizes a repo link, direct package URL, store URL, or shortcode (`owner/repo`,
 * `gh:owner/repo`, `gl:group/project`, or an `is.gd` shortcode like `abc123`) into an
 * `http://` or `https://` URL.
 */
public fun normalizeInstallSourceInput(rawInput: String): String? {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty() || trimmed.any(Char::isWhitespace)) return null
    if (trimmed.isHttpUrl()) return trimmed
    val lower = trimmed.lowercase()
    return when {
        lower.startsWith("gh:") -> expandHostShortcode(trimmed, 3, "github.com")
        lower.startsWith("github:") -> expandHostShortcode(trimmed, 7, "github.com")
        lower.startsWith("gl:") -> expandHostShortcode(trimmed, 3, "gitlab.com")
        lower.startsWith("gitlab:") -> expandHostShortcode(trimmed, 7, "gitlab.com")
        lower.startsWith("github.com/") || lower.startsWith("www.github.com/") ||
            lower.startsWith("gitlab.com/") || lower.startsWith("www.gitlab.com/") ||
            lower.startsWith("is.gd/") || lower.startsWith("www.is.gd/") ||
            lower.startsWith("v.gd/") || lower.startsWith("www.v.gd/") -> "https://$trimmed"
        ShortcodeRepoRegex.matches(trimmed) -> "https://github.com/$trimmed"
        ShortenerCodeRegex.matches(trimmed) -> "https://is.gd/$trimmed"
        else -> null
    }
}

private fun expandHostShortcode(trimmed: String, prefixLength: Int, host: String): String? {
    val rest = trimmed.substring(prefixLength).trimStart('/')
    return rest.takeIf { ShortcodeRepoRegex.matches(it) }?.let { "https://$host/$it" }
}

public fun isShortenerUrl(url: String): Boolean {
    val trimmed = url.trim()
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd < 0) return false
    val hostPort = trimmed.substring(schemeEnd + 3).substringBefore('/').substringBefore('?').substringBefore('#')
    val host = hostPort.substringBefore(':').lowercase()
    return host == "is.gd" || host == "www.is.gd" || host == "v.gd" || host == "www.v.gd"
}

public fun resolveEchoUpdateSource(manifest: EchoManifest): EchoUpdateSource? {
    val updateUrl = manifest.updateUrl?.trim()?.takeIf(String::isNotEmpty)
    if (updateUrl != null) {
        return parseEchoUpdateSource(updateUrl, allowCatalogFallback = true)
    }
    val repoUrl = manifest.repoUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return parseEchoUpdateSource(repoUrl, allowCatalogFallback = false)
}

public fun parseEchoUpdateSource(
    rawUrl: String,
    allowCatalogFallback: Boolean = true,
): EchoUpdateSource? {
    val trimmed = rawUrl.trim()
    if (!trimmed.isHttpUrl()) return null

    val schemeEnd = trimmed.indexOf("://")
    val scheme = trimmed.substring(0, schemeEnd).lowercase()
    val withoutQuery = trimmed.substring(schemeEnd + 3).substringBefore('#').substringBefore('?')
    val slashIdx = withoutQuery.indexOf('/')
    val hostPort = (if (slashIdx >= 0) withoutQuery.substring(0, slashIdx) else withoutQuery).lowercase()
    val host = hostPort.substringBefore(':')
    val path = if (slashIdx >= 0) withoutQuery.substring(slashIdx + 1) else ""
    val segments = path.split('/').filter(String::isNotEmpty)

    // Explicit JSON catalog URL (e.g. raw.githubusercontent.com/.../catalog.json or custom host).
    if (withoutQuery.endsWith(".json", ignoreCase = true) && host != "api.github.com" && "/api/v4/projects/" !in withoutQuery.lowercase()) {
        return EchoUpdateSource.CatalogUrl(trimmed)
    }

    // GitHub web or API URLs.
    if (host == "github.com" || host == "www.github.com") {
        return if (segments.size >= 2) githubRepoOrNull(segments[0], segments[1]) else null
    }
    if (host == "api.github.com" && segments.size >= 3 && segments[0].equals("repos", ignoreCase = true)) {
        return githubRepoOrNull(segments[1], segments[2])
    }

    // GitLab API URLs: https://<host>/api/v4/projects/<id-or-encoded-path>/releases...
    parseGitLabApiSource(segments, hostPort, scheme)?.let { return it }

    // GitLab web URLs (gitlab.com, self-hosted gitlab.* domains, or /-/releases URLs).
    val dashIndex = segments.indexOf("-")
    val isGitLabHost = host == "gitlab.com" || host == "www.gitlab.com" || host.contains("gitlab")
    val hasGitLabReleaseSegment = dashIndex >= 2 && segments.getOrNull(dashIndex + 1).equals("releases", ignoreCase = true)
    if (isGitLabHost || hasGitLabReleaseSegment) {
        return parseGitLabWebSource(segments, dashIndex, hostPort, scheme)
    }

    return if (allowCatalogFallback) EchoUpdateSource.CatalogUrl(trimmed) else null
}

private fun githubRepoOrNull(owner: String, rawRepo: String): EchoUpdateSource.GitHubRepo? {
    val repo = rawRepo.removeSuffix(".git")
    if (owner.isEmpty() || repo.isEmpty()) return null
    return EchoUpdateSource.GitHubRepo(owner = owner, repo = repo)
}

private fun parseGitLabApiSource(
    segments: List<String>,
    hostPort: String,
    scheme: String,
): EchoUpdateSource.GitLabProject? {
    val apiV4Index = segments.indexOfFirst { it.equals("api", ignoreCase = true) }
    val isProjectsApi = apiV4Index >= 0 &&
        segments.size > apiV4Index + 3 &&
        segments[apiV4Index + 1].equals("v4", ignoreCase = true) &&
        segments[apiV4Index + 2].equals("projects", ignoreCase = true)
    if (!isProjectsApi) return null

    val decodedProject = percentDecodeUtf8(segments[apiV4Index + 3]).trim('/')
    if (decodedProject.isEmpty()) return null
    return EchoUpdateSource.GitLabProject(
        host = hostPort,
        projectPath = decodedProject,
        scheme = scheme,
    )
}

private fun parseGitLabWebSource(
    segments: List<String>,
    dashIndex: Int,
    hostPort: String,
    scheme: String,
): EchoUpdateSource.GitLabProject? {
    val rawProjectSegments = when {
        dashIndex >= 0 -> segments.subList(0, dashIndex)
        segments.lastOrNull().equals("releases", ignoreCase = true) && segments.size >= 3 ->
            segments.subList(0, segments.lastIndex)
        else -> segments
    }
    if (rawProjectSegments.size < 2) return null

    val cleaned = rawProjectSegments.mapIndexed { index, segment ->
        if (index == rawProjectSegments.lastIndex) segment.removeSuffix(".git") else segment
    }.filter(String::isNotEmpty)
    if (cleaned.size < 2) return null

    return EchoUpdateSource.GitLabProject(
        host = hostPort,
        projectPath = cleaned.joinToString("/"),
        scheme = scheme,
    )
}

public fun extractEchoVersionToken(raw: String): String? {
    val clean = raw.trim()
    if (clean.isEmpty()) return null
    val match = VersionTokenRegex.find(clean) ?: return null
    return match.groupValues[1]
}

public fun compareEchoVersions(a: String, b: String): Int {
    val tokenA = extractEchoVersionToken(a) ?: a.trim().removePrefix("v").removePrefix("V")
    val tokenB = extractEchoVersionToken(b) ?: b.trim().removePrefix("v").removePrefix("V")
    if (tokenA == tokenB) return 0

    val noMetaA = tokenA.substringBefore('+')
    val noMetaB = tokenB.substringBefore('+')
    val coreA = noMetaA.substringBefore('-').split('.').mapNotNull { it.toLongOrNull() }
    val coreB = noMetaB.substringBefore('-').split('.').mapNotNull { it.toLongOrNull() }
    val maxCore = maxOf(coreA.size, coreB.size)
    for (i in 0 until maxCore) {
        val partA = coreA.getOrElse(i) { 0L }
        val partB = coreB.getOrElse(i) { 0L }
        if (partA != partB) return partA.compareTo(partB)
    }

    val preA = noMetaA.substringAfter('-', "").takeIf(String::isNotEmpty)
    val preB = noMetaB.substringAfter('-', "").takeIf(String::isNotEmpty)
    if (preA == null && preB == null) return 0
    if (preA == null) return 1 // stable > prerelease
    if (preB == null) return -1

    val partsA = preA.split('.')
    val partsB = preB.split('.')
    val maxPre = maxOf(partsA.size, partsB.size)
    for (i in 0 until maxPre) {
        val idA = partsA.getOrNull(i) ?: return -1
        val idB = partsB.getOrNull(i) ?: return 1
        if (idA == idB) continue
        val numA = idA.toLongOrNull()
        val numB = idB.toLongOrNull()
        return when {
            numA != null && numB != null -> numA.compareTo(numB)
            numA != null -> -1 // numeric identifiers have lower precedence than non-numeric in SemVer
            numB != null -> 1
            else -> idA.compareTo(idB, ignoreCase = true)
        }
    }
    return 0
}

public fun isEchoUpdateNewer(
    currentVersion: String,
    currentVersionCode: Int,
    remoteVersion: String?,
    remoteVersionCode: Int? = null,
): Boolean {
    if (remoteVersionCode != null && remoteVersionCode != currentVersionCode) {
        return remoteVersionCode > currentVersionCode
    }
    if (!remoteVersion.isNullOrBlank()) {
        return compareEchoVersions(remoteVersion, currentVersion) > 0
    }
    return false
}
